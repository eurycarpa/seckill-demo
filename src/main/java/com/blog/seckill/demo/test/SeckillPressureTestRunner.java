package com.blog.seckill.demo.test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.blog.seckill.demo.api.PaymentCallbackController;
import com.blog.seckill.demo.api.SeckillController;
import com.blog.seckill.demo.cache.SoldOutLocalCache;
import com.blog.seckill.demo.model.BuyRequest;
import com.blog.seckill.demo.model.BuyResult;
import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.mq.OrderOutboxDispatcher;
import com.blog.seckill.demo.order.OrderEntity;
import com.blog.seckill.demo.order.OrderRepository;
import com.blog.seckill.demo.order.OrderService;
import com.blog.seckill.demo.order.OrderTimeoutHandler;
import com.blog.seckill.demo.reconcile.StockReconcileJob;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.redis.TicketStockInitializer;
import com.blog.seckill.demo.security.GatewayAttestationService;
import com.blog.seckill.demo.stock.ShardRouter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 升级版工业级高并发防超卖对账压测程序 —— 模拟多波次秒杀、支付/超时取消极致竞态、改价保护与对账补偿。
 */
@Component
@ConditionalOnProperty(prefix = "seckill.demo", name = "pressure-test", havingValue = "true")
public class SeckillPressureTestRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeckillPressureTestRunner.class);

    /** 相对基线并发倍数（基线：首波 340、第二波 100） */
    private static final int CONCURRENCY_SCALE = 100;

    /** 高并发下阶段等待上限（秒） */
    private static final int FIRST_WAVE_TIMEOUT_SEC = 600;
    private static final int SECOND_WAVE_TIMEOUT_SEC = 600;
    private static final int PAY_PHASE_TIMEOUT_SEC = 120;
    private static final int RACE_PHASE_TIMEOUT_SEC = 120;
    private static final int SECOND_PAY_TIMEOUT_SEC = 180;

    @Autowired
    private SeckillController controller;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private TicketStockInitializer stockInitializer;
    @Autowired
    private GatewayAttestationService gatewayAttestationService;
    @Autowired
    private OrderService orderService;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OrderTimeoutHandler timeoutHandler;
    @Autowired
    private StockReconcileJob reconcileJob;
    @Autowired
    private PaymentCallbackController paymentCallbackController;
    @Autowired
    private SoldOutLocalCache soldOutLocalCache;
    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public void run(String... args) throws Exception {
        long ticketId = 10086L;
        int totalStock = 100;
        long priceCent = 8800L;
        long activePriceVersion = 12L;

        log.info("======================================================================");
        log.info("[压测] 🚀 开始执行工业级全生命周期及边缘竞态压测...");
        log.info("[压测] 👉 重新初始化 Redis 库存：100 张票（分 10 个分片），并发倍数 = {}", CONCURRENCY_SCALE);
        log.info("======================================================================");

        // 0. 清除旧数据与库记录
        orderRepository.deleteAllInBatch();
        
        // 彻底清空 Redis 历史残留 Key，防止上一次压测的幂等/去重/取消标记影响本次测试
        redis.deleteByPattern("ticket:" + ticketId + ":*");
        redis.deleteByPattern("pending:*");
        redis.deleteByPattern("cancel_done:*");
        redis.deleteByPattern("passenger:" + ticketId + ":*");
        redis.deleteByPattern("mq_sent:*");
        redis.deleteByPattern("outbox:*");
        redis.deleteByPattern("order_processed:*");
        
        stockInitializer.seed(ticketId, totalStock, priceCent, activePriceVersion);

        // 线程池使用 CachedThreadPool 避免 CyclicBarrier 固定线程大小引起的饥饿死锁
        ExecutorService threadPool = Executors.newCachedThreadPool();

        // ======================================================================
        // 阶段 1：首波秒杀 + 一人一票防刷 + 改价失效校验
        // ======================================================================
        int normalCount = 300 * CONCURRENCY_SCALE;
        int duplicatePassengerCount = 10 * CONCURRENCY_SCALE;
        int oldVersionCount = 30 * CONCURRENCY_SCALE;
        int totalFirstWave = normalCount + duplicatePassengerCount + oldVersionCount;

        CyclicBarrier firstBarrier = new CyclicBarrier(totalFirstWave);
        CountDownLatch firstWaveLatch = new CountDownLatch(totalFirstWave);
        CopyOnWriteArrayList<String> successOrders = new CopyOnWriteArrayList<>();
        
        AtomicInteger firstWaveQueuing = new AtomicInteger(0);
        AtomicInteger firstWaveSoldOut = new AtomicInteger(0);
        AtomicInteger firstWaveRejected = new AtomicInteger(0);
        AtomicInteger firstWaveVersionMismatch = new AtomicInteger(0);
        AtomicInteger firstWavePassengerDuplicate = new AtomicInteger(0);
        AtomicInteger firstWaveExceptionCount = new AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<Throwable> firstWaveLastException = new java.util.concurrent.atomic.AtomicReference<>();

        log.info("[压测] ⚡ 正在集结第一波 {} 个并发请求，准备同时开抢...", totalFirstWave);

        // 1.1 合法请求
        for (int i = 0; i < normalCount; i++) {
            final long userId = 20000L + i;
            final long passengerId = 30000L + i;
            final String orderNo = "ORD-W1-N-" + userId;
            threadPool.submit(() -> {
                try {
                    firstBarrier.await();
                    BuyRequest req = new BuyRequest();
                    req.setUserId(userId);
                    req.setTicketId(ticketId);
                    req.setPassengerId(passengerId);
                    req.setOrderNo(orderNo);
                    req.setToken("pressure-test-placeholder");

                    String attestation = gatewayAttestationService.generate(userId, ticketId, activePriceVersion);
                    BuyResult result = controller.buy(req, attestation);
                    int retries = 0;
                    while (result.getStatus() == BuyResult.Status.RETRY && retries < 5) {
                        Thread.sleep(10);
                        result = controller.buy(req, attestation);
                        retries++;
                    }

                    if (result.getStatus() == BuyResult.Status.QUEUING) {
                        firstWaveQueuing.incrementAndGet();
                        successOrders.add(orderNo);
                    } else if (result.getStatus() == BuyResult.Status.SOLD_OUT) {
                        firstWaveSoldOut.incrementAndGet();
                    } else {
                        firstWaveRejected.incrementAndGet();
                        if (firstWaveRejected.get() <= 5) {
                            log.warn("[压测] 第一波正常请求非 QUEUING/SOLD_OUT 状态: orderNo={} status={} message={}",
                                    orderNo, result.getStatus(), result.getMessage());
                        }
                    }
                } catch (Exception e) {
                    firstWaveExceptionCount.incrementAndGet();
                    firstWaveLastException.set(e);
                    log.error("[压测] 第一波正常请求线程执行发生异常: ", e);
                } finally {
                    firstWaveLatch.countDown();
                }
            });
        }

        // 1.2 一人一票重复请求 —— 固定同一个观演人
        final long dupPassengerId = 39999L;
        for (int i = 0; i < duplicatePassengerCount; i++) {
            final long userId = 21000L + i;
            final String orderNo = "ORD-W1-DUP-" + userId;
            threadPool.submit(() -> {
                try {
                    firstBarrier.await();
                    BuyRequest req = new BuyRequest();
                    req.setUserId(userId);
                    req.setTicketId(ticketId);
                    req.setPassengerId(dupPassengerId);
                    req.setOrderNo(orderNo);
                    req.setToken("pressure-test-placeholder");

                    String attestation = gatewayAttestationService.generate(userId, ticketId, activePriceVersion);
                    BuyResult result = controller.buy(req, attestation);

                    if (result.getStatus() == BuyResult.Status.QUEUING) {
                        firstWaveQueuing.incrementAndGet();
                        successOrders.add(orderNo);
                    } else {
                        if (result.getMessage().contains("本场次已购票") || result.getMessage().contains("观演人")) {
                            firstWavePassengerDuplicate.incrementAndGet();
                        } else {
                            firstWaveRejected.incrementAndGet();
                        }
                    }
                } catch (Exception e) {
                    firstWaveExceptionCount.incrementAndGet();
                    firstWaveLastException.set(e);
                    log.error("[压测] 第一波重复请求线程执行发生异常: ", e);
                } finally {
                    firstWaveLatch.countDown();
                }
            });
        }

        // 1.3 旧价格版本请求 —— 传入错误的 priceVersion 模拟改价后旧 token 失效
        for (int i = 0; i < oldVersionCount; i++) {
            final long userId = 22000L + i;
            final long passengerId = 32000L + i;
            final String orderNo = "ORD-W1-OLD-" + userId;
            final long invalidPriceVersion = 11L;
            threadPool.submit(() -> {
                try {
                    firstBarrier.await();
                    BuyRequest req = new BuyRequest();
                    req.setUserId(userId);
                    req.setTicketId(ticketId);
                    req.setPassengerId(passengerId);
                    req.setOrderNo(orderNo);
                    req.setToken("pressure-test-placeholder");

                    String attestation = gatewayAttestationService.generate(userId, ticketId, invalidPriceVersion);
                    BuyResult result = controller.buy(req, attestation);

                    if (result.getStatus() == BuyResult.Status.QUEUING) {
                        firstWaveQueuing.incrementAndGet();
                        successOrders.add(orderNo);
                    } else {
                        if (result.getMessage().contains("价格") || result.getMessage().contains("Token 无效")) {
                            firstWaveVersionMismatch.incrementAndGet();
                        } else {
                            firstWaveRejected.incrementAndGet();
                        }
                    }
                } catch (Exception e) {
                    firstWaveExceptionCount.incrementAndGet();
                    firstWaveLastException.set(e);
                    log.error("[压测] 第一波旧价格请求线程执行发生异常: ", e);
                } finally {
                    firstWaveLatch.countDown();
                }
            });
        }

        // 等待第一波线程全部彻底执行完成
        boolean firstWaveDone = firstWaveLatch.await(FIRST_WAVE_TIMEOUT_SEC, TimeUnit.SECONDS);
        if (!firstWaveDone) {
            log.warn("[压测] 第一波抢票线程未在 {} 秒内全部结束，继续向下运行...", FIRST_WAVE_TIMEOUT_SEC);
        }

        log.info("[压测] 第一波抢票执行完毕，开始初步统计...");
        log.info("[压测] 👉 成功拿到票（排队中）：{} 张", firstWaveQueuing.get());
        log.info("[压测] 👉 标记售罄（SOLD_OUT）的请求数：{} 张", firstWaveSoldOut.get());
        log.info("[压测] 👉 其它拒绝（REJECTED）的请求数：{} 张", firstWaveRejected.get());
        log.info("[压测] 👉 发生异常的请求数：{} 张", firstWaveExceptionCount.get());
        log.info("[压测] 👉 【边缘验证.一人一票】：成功拦截重复观演人请求数：{} 次", firstWavePassengerDuplicate.get());
        log.info("[压测] 👉 【边缘验证.改价保护】：成功拦截旧价格版本请求数：{} 次", firstWaveVersionMismatch.get());
        if (firstWaveExceptionCount.get() > 0 && firstWaveLastException.get() != null) {
            log.error("[压测] 🚨 第一波异常堆栈示例：", firstWaveLastException.get());
        }

        // 稍微等待 500ms 确保所有第一波的创单数据库事务全部彻底提交完成
        Thread.sleep(500);

        // ======================================================================
        // 阶段 2：支付与取消极致竞态测试
        // ======================================================================
        int totalSuccess = successOrders.size();
        log.info("[压测] ⚡ 进入阶段 2：模拟支付与超时取消。成功订单数 = {}", totalSuccess);
        
        // 动态划分订单，避免第一波未抢满 100 票时抛出 subList 越界异常
        int payLimit = totalSuccess * 50 / 100;
        int timeoutLimit = totalSuccess * 60 / 100;

        List<String> payOnlyList = new ArrayList<>(successOrders.subList(0, payLimit));
        List<String> timeoutOnlyList = new ArrayList<>(successOrders.subList(payLimit, timeoutLimit));
        List<String> raceList = new ArrayList<>(successOrders.subList(timeoutLimit, totalSuccess));

        // 2.1 极速支付组
        CountDownLatch payLatch = new CountDownLatch(payOnlyList.size());
        for (String orderNo : payOnlyList) {
            if (orderNo == null) {
                payLatch.countDown();
                continue;
            }
            threadPool.submit(() -> {
                try {
                    Thread.sleep((long) (Math.random() * 200));
                    simulatePaymentCallback(orderNo, priceCent);
                } catch (Exception e) {
                    log.error("模拟支付异常: ", e);
                } finally {
                    payLatch.countDown();
                }
            });
        }
        payLatch.await(PAY_PHASE_TIMEOUT_SEC, TimeUnit.SECONDS);

        // 2.2 超时取消组 —— 不支付，等待主线程稍后调用
        
        // 2.3 极致竞态组 —— 同一瞬间发起 markPaid 与 handleTimeout 竞争
        AtomicInteger racePaidCount = new AtomicInteger(0);
        AtomicInteger raceCancelledCount = new AtomicInteger(0);
        int raceCount = raceList.size();
        CyclicBarrier raceBarrier = new CyclicBarrier(raceCount > 0 ? raceCount * 2 : 1);
        CountDownLatch raceLatch = new CountDownLatch(raceCount > 0 ? raceCount * 2 : 1);

        for (String orderNo : raceList) {
            if (orderNo == null) {
                continue;
            }
            OrderEntity entity = orderRepository.findById(orderNo).orElse(null);
            final int shardId = entity != null ? entity.getShardId() : 0;

            // 支付线程
            threadPool.submit(() -> {
                try {
                    raceBarrier.await();
                    boolean ok = simulatePaymentCallback(orderNo, priceCent);
                    if (ok) {
                        racePaidCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    log.error("竞态支付异常: ", e);
                } finally {
                    raceLatch.countDown();
                }
            });

            // 取消线程
            threadPool.submit(() -> {
                try {
                    raceBarrier.await();
                    timeoutHandler.handleTimeout(orderNo, ticketId, shardId);
                } catch (Exception e) {
                    log.error("竞态取消异常: ", e);
                } finally {
                    raceLatch.countDown();
                }
            });
        }

        // 等待竞态线程全部执行完成
        if (raceCount > 0) {
            raceLatch.await(RACE_PHASE_TIMEOUT_SEC, TimeUnit.SECONDS);
        }

        // 主线程执行 2.2 的超时取消
        log.info("[压测] 主线程开始处理超时未支付订单...");
        for (String orderNo : timeoutOnlyList) {
            if (orderNo == null) {
                continue;
            }
            OrderEntity entity = orderRepository.findById(orderNo).orElse(null);
            int shardId = entity != null ? entity.getShardId() : 0;
            timeoutHandler.handleTimeout(orderNo, ticketId, shardId);
        }

        int cancelledInRace = 0;
        for (String orderNo : raceList) {
            if (orderNo == null) {
                continue;
            }
            OrderEntity entity = orderRepository.findById(orderNo).orElse(null);
            if (entity != null && entity.getStatus() == OrderService.OrderStatus.CANCELLED) {
                cancelledInRace++;
            }
        }
        raceCancelledCount.set(cancelledInRace);

        log.info("[压测] 阶段 2 竞态结果报告：");
        log.info("[压测] 👉 【边缘验证.状态互斥】：竞态 {} 个订单中：成功支付数 = {}，成功取消并回补数 = {} (之和期望为 {})",
                raceCount, racePaidCount.get(), raceCancelledCount.get(), raceCount);

        // 稍微等待 500ms 确保所有竞态与异步支付操作的数据库与 Redis 状态写盘同步
        Thread.sleep(500);


        // ======================================================================
        // 阶段 3：Outbox 卡住重试 + 孤儿 Pending 对账回补
        // ======================================================================
        log.info("[压测] ⚡ 进入阶段 3.1：模拟 Outbox 卡住（pending + outbox 但无 DB 订单）...");

        String stuckOrderNo = "ORD-PT-OUTBOX-" + UUID.randomUUID().toString().substring(0, 8);
        long stuckPassengerId = 99998L;
        injectManualPendingAndOutbox(
                ticketId, priceCent, activePriceVersion, stuckOrderNo, stuckPassengerId, 1);

        if (orderService.hasOrder(stuckOrderNo)) {
            throw new AssertionError("Outbox 卡住注入前 DB 不应已有订单: " + stuckOrderNo);
        }

        reconcileJob.run(ticketId);

        if (!orderService.hasOrder(stuckOrderNo)) {
            throw new AssertionError("对账应重试派发卡住的 Outbox 并完成创单: " + stuckOrderNo);
        }
        Map<String, String> stuckOutbox = redis.getOutboxEntry(stuckOrderNo);
        if (OrderOutboxDispatcher.STATUS_PENDING.equals(stuckOutbox.get("status"))) {
            throw new AssertionError("Outbox 派发后 status 不应仍为 PENDING: " + stuckOrderNo);
        }
        log.info("[压测] 👉 【边缘验证.Outbox 卡住重试】：orderNo={} 已落库，outbox.status={}",
                stuckOrderNo, stuckOutbox.get("status"));

        timeoutHandler.handleTimeout(stuckOrderNo, ticketId, 1);
        log.info("[压测] Outbox 恢复测试订单已超时取消并回补库存");

        log.info("[压测] ⚡ 进入阶段 3.2：模拟孤儿 Pending 订单并自动对账回补...");

        String orphanOrderNo = "ORD-PT-ORPHAN-" + UUID.randomUUID().toString().substring(0, 8);
        long orphanPassengerId = 99999L;
        injectManualPendingOnly(ticketId, priceCent, activePriceVersion, orphanOrderNo, orphanPassengerId, 0);

        long preReconcileRemain = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        log.info("[对账] 模拟创建孤儿 Pending 前 Redis 全局 remain = {}。手动运行对账服务...", preReconcileRemain);
        
        reconcileJob.run(ticketId);

        long postReconcileRemain = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        if (postReconcileRemain != preReconcileRemain + 1) {
            throw new AssertionError("孤儿 Pending 对账后 remain 应 +1，实际: "
                    + preReconcileRemain + " → " + postReconcileRemain);
        }
        log.info("[对账] 👉 【边缘验证.对账自动回补】：对账后 Redis 全局 remain = {} (期望相比对账前增加 1)", postReconcileRemain);

        // ======================================================================
        // 阶段 3.5：本地售罄缓存清除验证（取消回补后不应少卖）
        // ======================================================================
        log.info("[压测] ⚡ 进入阶段 3.5：验证 SoldOutLocalCache 取消回补后可重新抢票...");

        long remainBeforeCacheProbe = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        if (remainBeforeCacheProbe <= 0) {
            throw new AssertionError("缓存探测前应有可抢库存，remain=" + remainBeforeCacheProbe);
        }

        soldOutLocalCache.markGlobalSoldOut(ticketId);
        if (!soldOutLocalCache.isGlobalSoldOut(ticketId)) {
            throw new AssertionError("markGlobalSoldOut 后 isGlobalSoldOut 应返回 true");
        }

        BuyRequest cacheProbeReq = new BuyRequest();
        cacheProbeReq.setUserId(88801L);
        cacheProbeReq.setTicketId(ticketId);
        cacheProbeReq.setPassengerId(88802L);
        cacheProbeReq.setOrderNo("ORD-PT-CACHE-PROBE");
        cacheProbeReq.setToken("pressure-test-placeholder");
        String cacheProbeAttestation = gatewayAttestationService.generate(88801L, ticketId, activePriceVersion);
        BuyResult cacheProbeResult = controller.buy(cacheProbeReq, cacheProbeAttestation);
        if (cacheProbeResult.getStatus() != BuyResult.Status.SOLD_OUT) {
            throw new AssertionError("本地售罄缓存未短路请求，期望 SOLD_OUT，实际: "
                    + cacheProbeResult.getStatus());
        }
        log.info("[压测] 👉 【边缘验证.本地售罄缓存】：remain={} 时 Caffeine 全场标记可正确短路", remainBeforeCacheProbe);

        soldOutLocalCache.clear(ticketId, 0);
        if (soldOutLocalCache.isGlobalSoldOut(ticketId)) {
            throw new AssertionError("clear 后全场售罄标记应已失效");
        }
        log.info("[压测] 👉 【边缘验证.本地售罄缓存】：模拟 cancel 触发的 clear 后标记已清除，可进入第二波");

        // ======================================================================
        // 阶段 4：第二波并发秒杀抢回补库存
        // ======================================================================
        long availableStock = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        int secondWaveConcurrency = 100 * CONCURRENCY_SCALE;
        log.info("[压测] ⚡ 进入阶段 4：第二波抢回补库存。并发 {}，Redis 实际可抢库存数 = {}",
                secondWaveConcurrency, availableStock);
        CyclicBarrier secondBarrier = new CyclicBarrier(secondWaveConcurrency);
        CountDownLatch secondWaveLatch = new CountDownLatch(secondWaveConcurrency);
        CopyOnWriteArrayList<String> secondSuccessOrders = new CopyOnWriteArrayList<>();
        
        AtomicInteger secondWaveQueuing = new AtomicInteger(0);
        AtomicInteger secondWaveSoldOut = new AtomicInteger(0);
        AtomicInteger secondWaveExceptionCount = new AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<Throwable> secondWaveLastException = new java.util.concurrent.atomic.AtomicReference<>();

        for (int i = 0; i < secondWaveConcurrency; i++) {
            final long userId = 30000L + i;
            final long passengerId = 40000L + i;
            final String orderNo = "ORD-W2-N-" + userId;
            
            threadPool.submit(() -> {
                try {
                    secondBarrier.await();
                    BuyRequest req = new BuyRequest();
                    req.setUserId(userId);
                    req.setTicketId(ticketId);
                    req.setPassengerId(passengerId);
                    req.setOrderNo(orderNo);
                    req.setToken("pressure-test-placeholder");

                    String attestation = gatewayAttestationService.generate(userId, ticketId, activePriceVersion);
                    BuyResult result = controller.buy(req, attestation);
                    int retries = 0;
                    while (result.getStatus() == BuyResult.Status.RETRY && retries < 5) {
                        Thread.sleep(10);
                        result = controller.buy(req, attestation);
                        retries++;
                    }

                    if (result.getStatus() == BuyResult.Status.QUEUING) {
                        secondWaveQueuing.incrementAndGet();
                        secondSuccessOrders.add(orderNo);
                    } else if (result.getStatus() == BuyResult.Status.SOLD_OUT) {
                        secondWaveSoldOut.incrementAndGet();
                    }
                } catch (Exception e) {
                    secondWaveExceptionCount.incrementAndGet();
                    secondWaveLastException.set(e);
                    log.error("[压测] 第二波线程发生异常: ", e);
                } finally {
                    secondWaveLatch.countDown();
                }
            });
        }

        // 等待第二波线程结束
        secondWaveLatch.await(SECOND_WAVE_TIMEOUT_SEC, TimeUnit.SECONDS);
        log.info("[压测] 第二波抢票完毕。成功抢到票（排队中）：{} 张 (Redis 可抢: {})，异常数: {}",
                secondWaveQueuing.get(), availableStock, secondWaveExceptionCount.get());
        if (secondWaveQueuing.get() > availableStock) {
            throw new AssertionError("第二波成功数不应超过 Redis 可抢库存: "
                    + secondWaveQueuing.get() + " > " + availableStock);
        }
        if (secondWaveExceptionCount.get() > 0 && secondWaveLastException.get() != null) {
            log.error("[压测] 🚨 第二波异常堆栈示例：", secondWaveLastException.get());
        }

        // 第二波抢购成功的订单，全部延迟支付
        CountDownLatch secondPayLatch = new CountDownLatch(secondSuccessOrders.size());
        for (String orderNo : secondSuccessOrders) {
            threadPool.submit(() -> {
                try {
                    Thread.sleep((long) (Math.random() * 100));
                    simulatePaymentCallback(orderNo, priceCent);
                } catch (Exception e) {
                    log.error("第二波模拟支付异常: ", e);
                } finally {
                    secondPayLatch.countDown();
                }
            });
        }

        // 等待所有异步支付回调结束
        if (secondSuccessOrders.size() > 0) {
            secondPayLatch.await(SECOND_PAY_TIMEOUT_SEC, TimeUnit.SECONDS);
        }
        threadPool.shutdown();

        // 稍微等待 500ms 确保所有第二波的支付事务彻底提交完成
        Thread.sleep(500);

        // ======================================================================
        // 阶段 5：自洽对账审计（终极核对）
        // ======================================================================
        long finalRemain = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        long sumShards = 0;
        for (int i = 0; i < 10; i++) {
            sumShards += redis.getLong(ShardRouter.shardStockKey(ticketId, i), 0);
        }

        long dbPaidCount = orderRepository.findAll().stream()
                .filter(o -> o.getStatus() == OrderService.OrderStatus.PAID)
                .count();

        long dbCancelledCount = orderRepository.findAll().stream()
                .filter(o -> o.getStatus() == OrderService.OrderStatus.CANCELLED)
                .count();

        // 扫描并计算最终残留的孤儿 Pending 订单数（在 Redis 中存在 pending 但在数据库中没有订单的）
        long finalOrphanPendingCount = redis.scanPendingOrderNos().stream()
                .filter(orderNo -> !orderService.hasOrder(orderNo))
                .count();

        // 统计 Redis 中所有残留的 Pending 订单数
        long totalPendingCount = redis.scanPendingOrderNos().size();

        // 仅统计仍为 UNPAID 的 pending（已支付订单的 pending 键按设计保留至 TTL，不应重复计入库存）
        long unpaidPendingCount = redis.scanPendingOrderNos().stream()
                .filter(orderNo -> {
                    OrderService.OrderStatus status = orderService.getStatus(orderNo);
                    return status == null || status == OrderService.OrderStatus.UNPAID;
                })
                .count();

        log.info("======================================================================");
        log.info("[对账] 🏁 升级版压测审计结束！终极报告：");
        log.info("[对账] 👉 Redis 最终全局剩余库存 = {}", finalRemain);
        log.info("[对账] 👉 Redis 10个分片库存汇总 = {}", sumShards);
        log.info("[对账] 👉 Redis 最终残留孤儿 Pending 订单数 = {}", finalOrphanPendingCount);
        log.info("[对账] 👉 Redis 全部 Pending 订单数 = {}（其中 UNPAID = {}）", totalPendingCount, unpaidPendingCount);
        log.info("[对账] 👉 数据库已支付 (PAID) 订单数 = {}", dbPaidCount);
        log.info("[对账] 👉 数据库已取消 (CANCELLED) 订单数 = {}", dbCancelledCount);
        log.info("[对账] 👉 数据库总订单数 = {}", orderRepository.count());
        log.info("[对账] ----------------------------------------------------------------");

        // 终极自洽校验公式：
        // 已支付数 + Redis 全局剩余 + 未支付 Pending 数 = 物理总库存 (100)
        long totalStockCalculated = dbPaidCount + finalRemain + unpaidPendingCount;
        long expectedTotalStock = totalStock;
        boolean success = (totalStockCalculated == expectedTotalStock) && (finalRemain == sumShards);
        
        if (success) {
            log.info("[对账] 🎉 终极核对结论：【成功】。在改价拦截、一人一票、支付回调 HTTP、支付/取消瞬间极致竞态、Outbox 卡住重试、孤儿 Pending 自动对账回补、本地售罄缓存清除等全链复杂场景下，最终订单数据与 Redis 库存实现完美自洽，未发生任何超卖或少卖！");
        } else {
            throw new AssertionError("[对账] 终极核对失败：数据出现偏差，存在超卖或少卖缺陷！"
                    + " calculated=" + totalStockCalculated + " expected=" + expectedTotalStock
                    + " remain=" + finalRemain + " sumShards=" + sumShards);
        }
        log.info("======================================================================");
    }

    /** 走 PaymentCallbackController HTTP 路径模拟支付（§五.3 支付回调） */
    private boolean simulatePaymentCallback(String orderNo, long priceCent) {
        Map<String, Object> resp = paymentCallbackController.onCallback(
                new PaymentCallbackController.PaymentCallbackRequest(orderNo, priceCent, priceCent, "MOCK"));
        Object paid = resp.get("paid");
        return Boolean.TRUE.equals(paid);
    }

    private void injectManualPendingOnly(
            long ticketId,
            long priceCent,
            long priceVersion,
            String orderNo,
            long passengerId,
            int shardId) {
        redis.decr(ShardRouter.totalRemainKey(ticketId));
        redis.decr(ShardRouter.shardStockKey(ticketId, shardId));
        injectPendingHash(ticketId, priceCent, priceVersion, orderNo, passengerId, shardId);
    }

    private void injectManualPendingAndOutbox(
            long ticketId,
            long priceCent,
            long priceVersion,
            String orderNo,
            long passengerId,
            int shardId) throws JsonProcessingException {
        redis.decr(ShardRouter.totalRemainKey(ticketId));
        redis.decr(ShardRouter.shardStockKey(ticketId, shardId));
        injectPendingHash(ticketId, priceCent, priceVersion, orderNo, passengerId, shardId);

        OrderContext ctx = new OrderContext();
        ctx.setOrderNo(orderNo);
        ctx.setUserId(88888L);
        ctx.setTicketId(ticketId);
        ctx.setPassengerId(passengerId);
        ctx.setShardId(shardId);
        ctx.setSnapshotPrice(priceCent);
        ctx.setPriceVersion(priceVersion);

        String payload = objectMapper.writeValueAsString(ctx);
        long cancelAt = Instant.now().plusSeconds(600).getEpochSecond();
        redis.enqueueOutbox(orderNo, payload, cancelAt, 86400);
    }

    private void injectPendingHash(
            long ticketId,
            long priceCent,
            long priceVersion,
            String orderNo,
            long passengerId,
            int shardId) {
        String pendingKey = ShardRouter.pendingOrderKey(orderNo);
        Map<String, String> pendingMap = new HashMap<>();
        pendingMap.put("shard_id", String.valueOf(shardId));
        pendingMap.put("snapshot_price", String.valueOf(priceCent));
        pendingMap.put("price_version", String.valueOf(priceVersion));
        pendingMap.put("ticket_id", String.valueOf(ticketId));
        pendingMap.put("passenger_id", String.valueOf(passengerId));
        redis.hashPutAll(pendingKey, pendingMap);
        redis.expire(pendingKey, 86400);
    }
}

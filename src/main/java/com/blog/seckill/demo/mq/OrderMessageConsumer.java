package com.blog.seckill.demo.mq;

import com.blog.seckill.demo.api.SseNotifier;
import com.blog.seckill.demo.coupon.CouponTccService;
import com.blog.seckill.demo.model.DuplicateOrderException;
import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.order.OrderService;
import com.blog.seckill.demo.order.OrderSnapshotService;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.RedisStockService;
import com.blog.seckill.demo.stock.ShardRouter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * MQ 消息消费者 —— 幂等创单。
 */
@Component
public class OrderMessageConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderMessageConsumer.class);

    private static final int PROCESSED_TTL_SECONDS = 86_400;

    @Autowired
    private OrderService orderService;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private RedisStockService stockService;
    @Autowired
    private SseNotifier sseNotifier;
    @Autowired
    private CouponTccService couponTccService;
    @Autowired
    private OrderSnapshotService orderSnapshotService;

    public void onMessage(OrderContext ctx) {
        String bizKey = ShardRouter.orderProcessedKey(ctx.getOrderNo());
        if (!tryMarkProcessed(bizKey)) {
            log.info("[示例代码] Redis 幂等命中，重复消息直接 ACK orderNo={}", ctx.getOrderNo());
            return;
        }

        try {
            if (ctx.getCouponId() != null && ctx.getCouponId() > 0) {
                String txId = ctx.getTxId() != null ? ctx.getTxId() : ctx.getOrderNo();
                if (!couponTccService.tryLock(txId, ctx.getCouponId())) {
                    stockService.restoreStock(ctx.getTicketId(), ctx.getShardId(), ctx.getOrderNo());
                    orderSnapshotService.writeFailed(ctx.getOrderNo(), "优惠券 TCC Try 失败");
                    notifyClient(ctx.getOrderNo(), "FAILED");
                    return;
                }
            }
            orderService.createOrder(ctx);
            orderSnapshotService.writeSuccess(ctx.getOrderNo());
            notifyClient(ctx.getOrderNo(), "SUCCESS");

        } catch (DuplicateOrderException e) {
            if (e.getReason() == DuplicateOrderException.Reason.PASSENGER) {
                stockService.restoreStock(ctx.getTicketId(), ctx.getShardId(), ctx.getOrderNo());
                couponTccService.cancel(ctx.getOrderNo());
                log.warn("[示例代码] 观演人重复购票（兜底），已回补 Redis orderNo={} passengerId={}",
                        ctx.getOrderNo(), ctx.getPassengerId());
            } else {
                log.info("[示例代码] orderNo 重复，忽略重复消息 orderNo={}", ctx.getOrderNo());
            }

        } catch (Exception e) {
            log.warn("[示例代码] 创单失败，等待 MQ 重试 / 死信 orderNo={}", ctx.getOrderNo(), e);
            try {
                redis.del(bizKey);
            } catch (Exception ex) {
                log.warn("[示例代码] 清理 Redis 幂等 Key 失败", ex);
            }
            throw e;
        }
    }

    private boolean tryMarkProcessed(String bizKey) {
        return redis.setIfAbsent(bizKey, "1", PROCESSED_TTL_SECONDS);
    }

    private void notifyClient(String orderNo, String status) {
        try {
            redis.publish("seckill:order:result", orderNo + ":" + status);
        } catch (Exception e) {
            log.warn("[示例代码] Redis Pub/Sub 推送失败，跳过: {}", e.getMessage());
        }
        sseNotifier.push(orderNo, status);
        log.debug("[Redis] Pub/Sub + SSE 通知前端 orderNo={} status={}", orderNo, status);
    }
}

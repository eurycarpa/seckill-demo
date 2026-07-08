package com.blog.seckill.demo.config;

import java.util.Map;

import com.blog.seckill.demo.api.SeckillController;
import com.blog.seckill.demo.model.BuyRequest;
import com.blog.seckill.demo.model.BuyResult;
import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.mq.OrderMessageConsumer;
import com.blog.seckill.demo.order.OrderTimeoutHandler;
import com.blog.seckill.demo.price.PriceSnapshotService;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.ShardRouter;
import com.blog.seckill.demo.token.SeckillTokenService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 可选的 CLI 时序演示：预扣 → MQ 消费 → 超时取消回补。
 * <p>
 * 开启方式：{@code seckill.demo.run-sequence=true} 或 {@code --seckill.demo.run-sequence=true}
 */
@Component
@ConditionalOnProperty(prefix = "seckill.demo", name = "run-sequence", havingValue = "true")
public class DemoSequenceRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSequenceRunner.class);

    @Autowired
    private SeckillProperties properties;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private SeckillTokenService tokenService;
    @Autowired
    private PriceSnapshotService priceService;
    @Autowired
    private OrderMessageConsumer consumer;
    @Autowired
    private OrderTimeoutHandler timeoutHandler;
    @Autowired
    private SeckillController controller;

    @Override
    public void run(String... args) {
        SeckillProperties.Demo demo = properties.getDemo();
        long ticketId = demo.getTicketId();
        long userId = 10001L;

        long priceVersion = priceService.currentVersion(ticketId);
        String token = tokenService.generateToken(userId, ticketId, priceVersion);

        BuyRequest req = new BuyRequest();
        req.setOrderNo("ORD-" + System.currentTimeMillis());
        req.setUserId(userId);
        req.setTicketId(ticketId);
        req.setPassengerId(20001L);
        req.setToken(token);

        log.info("========== Demo 时序：1. 用户点击抢购 ==========");
        BuyResult result = controller.buy(req, null);
        log.info(">>> 同步返回: {} / {}", result.getStatus(), result.getMessage());

        if (result.getStatus() != BuyResult.Status.QUEUING) {
            log.info("预扣未成功，跳过后续步骤");
            return;
        }

        if (properties.getMq().isSyncMode()) {
            log.info("========== Demo 时序：2~3 已由 sync-mode MQ 异步处理 ==========");
            return;
        }

        log.info("========== Demo 时序：2. MQ 消费者落库（手动模拟）==========");
        Map<String, String> pending = redis.hashGetAll(ShardRouter.pendingOrderKey(req.getOrderNo()));
        OrderContext ctx = new OrderContext();
        ctx.setOrderNo(req.getOrderNo());
        ctx.setUserId(userId);
        ctx.setTicketId(ticketId);
        ctx.setPassengerId(20001L);
        ctx.setShardId(Integer.parseInt(pending.get("shard_id")));
        ctx.setSnapshotPrice(Long.parseLong(pending.get("snapshot_price")));
        ctx.setPriceVersion(Long.parseLong(pending.get("price_version")));
        consumer.onMessage(ctx);

        log.info("========== Demo 时序：3. 超时取消 → Redis 回补 ==========");
        timeoutHandler.handleTimeout(req.getOrderNo(), ticketId, ctx.getShardId());
    }
}

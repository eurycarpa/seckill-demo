package com.blog.seckill.demo.reconcile;

import java.util.Map;

import com.blog.seckill.demo.cache.SoldOutLocalCache;
import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.mq.OrderOutboxDispatcher;
import com.blog.seckill.demo.order.OrderService;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.RedisStockService;
import com.blog.seckill.demo.stock.ShardRouter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 库存与订单对账 —— Redis 内部一致性 + 孤儿 pending / 卡住 Outbox 补偿。
 * <p>
 * 扫描 {@code pending:*} 时，若 DB 已有订单（含已 PAID），直接跳过：此时 pending 可能仍存在
 * （支付后不删 pending 为示例代码有意设计），不应误判为孤儿并回补库存。
 */
@Component
public class StockReconcileJob {

    private static final Logger log = LoggerFactory.getLogger(StockReconcileJob.class);

    @Autowired
    private SeckillProperties properties;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private ShardRouter shardRouter;
    @Autowired
    private OrderService orderService;
    @Autowired
    private RedisStockService stockService;
    @Autowired
    private SoldOutLocalCache soldOutLocalCache;
    @Autowired
    private OrderOutboxDispatcher outboxDispatcher;

    @Scheduled(cron = "${seckill.reconcile.cron:0 0/5 * * * ?}")
    public void runScheduled() {
        if (properties.getReconcile().isEnabled()) {
            run(properties.getReconcile().getTicketId());
        }
    }

    public void run(long ticketId) {
        log.info("[对账] ===== 开始 ticket={} =====", ticketId);

        long remain = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        long sumShards = 0;
        for (int i = 0; i < shardRouter.getShardCount(); i++) {
            sumShards += redis.getLong(ShardRouter.shardStockKey(ticketId, i), 0);
        }

        if (remain != sumShards) {
            log.warn("[对账] Redis 内部一致性破坏 remain={} sumShards={}", remain, sumShards);
        } else {
            log.info("[对账] Redis 内部一致性正常 remain={} sumShards={}", remain, sumShards);
        }

        reconcileOrphanPendingAndOutbox(ticketId);

        log.info("[对账] ===== 结束 =====");
    }

    private void reconcileOrphanPendingAndOutbox(long ticketId) {
        for (String orderNo : redis.scanPendingOrderNos()) {
            if (orderService.hasOrder(orderNo)) {
                continue;
            }

            Map<String, String> pending = redis.hashGetAll(ShardRouter.pendingOrderKey(orderNo));
            if (pending.isEmpty()) {
                continue;
            }

            long pendingTicketId = Long.parseLong(pending.getOrDefault("ticket_id", "0"));
            if (pendingTicketId != ticketId) {
                continue;
            }

            Map<String, String> outbox = redis.getOutboxEntry(orderNo);
            if (!outbox.isEmpty()
                    && OrderOutboxDispatcher.STATUS_PENDING.equals(outbox.get("status"))) {
                log.warn("[对账] Outbox 卡住，重试派发 orderNo={}", orderNo);
                outboxDispatcher.dispatchNow(orderNo);
                continue;
            }

            if (!outbox.isEmpty()) {
                continue;
            }

            int shardId = Integer.parseInt(pending.getOrDefault("shard_id", "-1"));
            if (shardId < 0) {
                continue;
            }

            int restored = stockService.restoreStock(pendingTicketId, shardId, orderNo);
            if (restored == 1) {
                soldOutLocalCache.clear(pendingTicketId, shardId);
                log.warn("[对账] 孤儿 pending 已回补库存 orderNo={} shard={}", orderNo, shardId);
            }
        }
    }
}

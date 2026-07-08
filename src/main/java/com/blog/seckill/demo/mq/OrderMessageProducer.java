package com.blog.seckill.demo.mq;

import java.time.Instant;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.RedisStockService;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * MQ 消息生产者 —— 通过 Outbox Pattern 原子写入创单 + 延迟取消载荷。
 */
@Component
public class OrderMessageProducer {

    private static final Logger log = LoggerFactory.getLogger(OrderMessageProducer.class);

    private static final String TOPIC = "ticket_order_topic";
    private static final int OUTBOX_TTL_SECONDS = 86_400;

    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private RedisStockService stockService;
    @Autowired
    private SeckillProperties properties;
    @Autowired
    private OrderOutboxDispatcher outboxDispatcher;
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 预扣成功后：Outbox 原子入队（创单 + cancel_at），再由 Dispatcher 可靠派发。
     *
     * @return true=本次新入队；false=此前已入队（幂等跳过）
     */
    public boolean sendCreateOrderMessage(OrderContext ctx) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(ctx);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("OrderContext 序列化失败 orderNo=" + ctx.getOrderNo(), e);
        }

        int delaySeconds = properties.getMq().getPaymentTimeoutSeconds();
        long cancelAt = Instant.now().plusSeconds(delaySeconds).getEpochSecond();

        int enqueued = redis.enqueueOutbox(ctx.getOrderNo(), payload, cancelAt, OUTBOX_TTL_SECONDS);
        if (enqueued == 0) {
            log.info("[Outbox] 已入队过，跳过重复 orderNo={}", ctx.getOrderNo());
            return false;
        }

        try {
            log.debug("[Outbox] 原子入队成功 (Topic={}) orderNo={} shard={} cancelAt={}",
                    TOPIC, ctx.getOrderNo(), ctx.getShardId(), cancelAt);

            if (properties.getMq().isSyncMode()) {
                outboxDispatcher.dispatchNow(ctx.getOrderNo());
            }
            return true;
        } catch (RuntimeException e) {
            try {
                redis.del(
                        com.blog.seckill.demo.stock.ShardRouter.mqSentKey(ctx.getOrderNo()),
                        com.blog.seckill.demo.stock.ShardRouter.outboxKey(ctx.getOrderNo()));
                stockService.restoreStock(ctx.getTicketId(), ctx.getShardId(), ctx.getOrderNo());
            } catch (Exception ex) {
                log.error("[Outbox] 入队后派发失败，清理/回补二次异常 orderNo={}", ctx.getOrderNo(), ex);
            }
            log.error("[Outbox] 派发失败，已尝试回补 Redis orderNo={}", ctx.getOrderNo(), e);
            throw e;
        }
    }
}

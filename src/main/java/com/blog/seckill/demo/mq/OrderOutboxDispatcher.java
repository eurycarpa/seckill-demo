package com.blog.seckill.demo.mq;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.order.OrderTimeoutHandler;
import com.blog.seckill.demo.redis.SeckillRedisClient;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Outbox 可靠投递：创单与延迟取消写在同一条 Redis 记录里，由调度器异步派发，避免双 MQ 非原子。
 */
@Component
public class OrderOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(OrderOutboxDispatcher.class);

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_CREATE_SENT = "CREATE_SENT";
    public static final String STATUS_DONE = "DONE";

    private final ConcurrentHashMap<String, Boolean> cancelScheduled = new ConcurrentHashMap<>();
    private final SeckillRedisClient redis;
    private final OrderMessageConsumer consumer;
    private final OrderTimeoutHandler timeoutHandler;
    private final TaskScheduler taskScheduler;
    private final ObjectMapper objectMapper;

    public OrderOutboxDispatcher(
            SeckillRedisClient redis,
            OrderMessageConsumer consumer,
            OrderTimeoutHandler timeoutHandler,
            TaskScheduler taskScheduler,
            ObjectMapper objectMapper) {
        this.redis = redis;
        this.consumer = consumer;
        this.timeoutHandler = timeoutHandler;
        this.taskScheduler = taskScheduler;
        this.objectMapper = objectMapper;
    }

    /**
     * 立即尝试派发指定 orderNo 的 Outbox（sync-mode 或手动补偿时调用）。
     */
    public void dispatchNow(String orderNo) {
        dispatchEntry(orderNo);
    }

    /** 扫描卡住的 PENDING / CREATE_SENT Outbox，重试派发 */
    @Scheduled(fixedDelayString = "${seckill.outbox.dispatch-interval-ms:1000}")
    public void scanPendingOutbox() {
        for (String orderNo : redis.scanOutboxOrderNos()) {
            dispatchEntry(orderNo);
        }
    }

    private void dispatchEntry(String orderNo) {
        Map<String, String> entry = redis.getOutboxEntry(orderNo);
        if (entry.isEmpty()) {
            return;
        }

        String status = entry.getOrDefault("status", STATUS_PENDING);
        if (STATUS_DONE.equals(status)) {
            return;
        }

        OrderContext ctx;
        try {
            ctx = objectMapper.readValue(entry.get("payload"), OrderContext.class);
        } catch (JsonProcessingException e) {
            log.error("[Outbox] 反序列化失败 orderNo={}", orderNo, e);
            return;
        }

        if (STATUS_PENDING.equals(status)) {
            consumer.onMessage(ctx);
            redis.updateOutboxStatus(orderNo, STATUS_CREATE_SENT);
            log.debug("[Outbox] 创单消息已派发 orderNo={}", orderNo);
            entry = redis.getOutboxEntry(orderNo);
            status = entry.getOrDefault("status", STATUS_CREATE_SENT);
        }

        if (STATUS_CREATE_SENT.equals(status)
                && "0".equals(entry.getOrDefault("cancel_scheduled", "0"))
                && cancelScheduled.putIfAbsent(orderNo, Boolean.TRUE) == null) {
            long cancelAt = Long.parseLong(entry.getOrDefault("cancel_at", "0"));
            long delaySeconds = Math.max(1, cancelAt - Instant.now().getEpochSecond());
            taskScheduler.schedule(
                    () -> {
                        timeoutHandler.handleTimeout(
                                ctx.getOrderNo(), ctx.getTicketId(), ctx.getShardId());
                        redis.updateOutboxStatus(orderNo, STATUS_DONE);
                        cancelScheduled.remove(orderNo);
                        log.debug("[Outbox] 延迟取消已触发 orderNo={}", orderNo);
                    },
                    Objects.requireNonNull(Instant.now().plusSeconds(delaySeconds)));
            redis.markOutboxCancelScheduled(orderNo);
            log.debug("[Outbox] 延迟取消已调度 orderNo={} delay={}s", orderNo, delaySeconds);
        }
    }
}

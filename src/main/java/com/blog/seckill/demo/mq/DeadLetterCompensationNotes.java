package com.blog.seckill.demo.mq;

/**
 * 死信队列补偿说明（§六.2 Redis 预扣成功但 MySQL 落库失败）。
 * <p>
 * <b>凶险场景</b>：Redis 已扣库存、MQ 已投递，但消费者写 MySQL 持续失败（如 DB 主库宕机）。
 * 用户没拿到票，库存却已扣掉 → 少卖 + 数据不一致。
 * <p>
 * <b>补偿闭环</b>：
 * <pre>
 *   消费者写库失败
 *        ↓ 指数退避重试
 *   重试耗尽 → 消息进死信队列（DLQ）
 *        ↓
 *   补偿服务消费 DLQ：
 *        1. Redis INCRBY 归还分片库存 + INCR remain（shardId 从 pending 读）
 *        2. soldOutLocalCache.clear(ticketId, shardId)
 *        3. 记录补偿流水，告警
 * </pre>
 * <p>
 * <b>与 StockReconcileJob 的关系</b>：死信是实时补偿；对账任务是每分钟终极守门（§七.2）。
 */
public final class DeadLetterCompensationNotes {

    private DeadLetterCompensationNotes() {
    }

    /*
     * @RocketMQMessageListener(topic = "ticket_order_DLQ", ...)
     * public void onDeadLetter(OrderContext ctx) {
     *     redisStockService.restoreStock(ctx.getTicketId(), ctx.getShardId(), ctx.getOrderNo());
     *     soldOutLocalCache.clear(ctx.getTicketId(), ctx.getShardId());
     *     alertService.send("DLQ 补偿完成 orderNo=" + ctx.getOrderNo());
     * }
     */
}

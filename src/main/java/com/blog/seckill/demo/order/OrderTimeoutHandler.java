package com.blog.seckill.demo.order;

import com.blog.seckill.demo.cache.SoldOutLocalCache;
import com.blog.seckill.demo.stock.RedisStockService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 超时未支付 → 取消订单 → 回补 Redis 库存。
 * <p>
 * <b>对应博文章节</b>：§五.3「超时取消与支付回调的竞态」、§六.2「订单未支付的回滚闭环」。
 * <p>
 * <b>触发方式</b>：RocketMQ 延迟消息（创单时同步投递，10 分钟后消费）。
 * <p>
 * <b>完整闭环</b>：
 * <pre>
 *   延迟消息到达
 *        ↓
 *   markCancelled（乐观锁 status=UNPAID）
 *        ↓ 影响行数=1          ↓ 影响行数=0（已支付）
 *   restoreStock 回补 Redis    直接 ACK，不做任何操作
 *        ↓
 *   clear 本地售罄缓存
 * </pre>
 */
@Component
public class OrderTimeoutHandler {

    private static final Logger log = LoggerFactory.getLogger(OrderTimeoutHandler.class);

    @Autowired
    private OrderService orderService;
    @Autowired
    private RedisStockService redisStockService;
    @Autowired
    private SoldOutLocalCache soldOutLocalCache;

    /**
     * 处理超时取消延迟消息。
     * <p>
     * <b>参数 shardId 从哪来？</b>
     * 创单时从 OrderContext 写入订单表，或从 Redis pending:{orderNo} 读取。
     * 必须是预扣时的分片，不能重新 hash(uid) 计算（可能还错分片）。
     * <p>
     * <b>幂等保证</b>：
     * 重复消费同一条取消消息时，markCancelled 返回 false，不会重复 INCRBY。
     *
     * @param orderNo  待取消订单号
     * @param ticketId 场次 ID
     * @param shardId  预扣时记录的分片 ID
     */
    public void handleTimeout(String orderNo, long ticketId, int shardId) {

        // Step 1：乐观锁取消订单
        // 若用户刚好在这瞬间完成支付，markCancelled 影响行数=0，竞态失败方直接退出
        boolean cancelled = orderService.markCancelled(orderNo);

        if (!cancelled) {
            // 订单已是 PAID 或 CANCELLED，绝不能回补库存！
            log.debug("[示例代码] 取消未生效（可能已支付），禁止回补库存 orderNo={}", orderNo);
            return;
        }

        // Step 2：回补 Redis 库存（还到原分片 + 增加全局 remain）
        int restored = redisStockService.restoreStock(ticketId, shardId, orderNo);

        if (restored != 1) {
            log.debug("[示例代码] 回补未执行 restored={} orderNo={}（0=已回补过，-1=pending 缺失需对账）",
                    restored, orderNo);
            return;
        }

        // Step 3：清除 JVM 本地售罄标记，让新流量重新穿透到 Redis 对齐
        // 否则本地缓存还在 TTL 内，有票却显示售罄（少卖）
        soldOutLocalCache.clear(ticketId, shardId);

        log.debug("[示例代码] 超时取消闭环完成 orderNo={} 库存已回补到分片 {}", orderNo, shardId);
    }
}

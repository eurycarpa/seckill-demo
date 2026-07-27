package com.blog.seckill.demo.stock;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 无座票库存分片路由器。
 * <p>
 * <b>对应博文章节</b>：§四.2（分片分摊热点 Key QPS）、§四.3（Fallback 防少卖）。
 * <p>
 * <b>为什么要把库存拆成 N 个 Redis Key？</b>
 * 单 Key 扛不住 10 万并发 DECR，拆成 10 个 Key 后每个只承受约 1/10 写 QPS。
 * <p>
 * <b>为什么不能在一个 Lua 里扣多个分片 Key？</b>
 * Redis Cluster 要求 Lua 操作的多个 Key 必须在同一 Slot；
 * 用 Hash Tag 强制同 Slot 又会让分片失去意义。
 * 因此：每次 Lua 只扣一个分片，Fallback 由 Java 层循环调用。
 * <p>
 * <b>本类还负责 Redis Key 命名约定</b>，与 resources/lua/deduct.lua 保持一致。
 */
@Component
public class ShardRouter {

    @Autowired
    private com.blog.seckill.demo.config.SeckillProperties properties;

    /** 库存分片总数，如 10 表示 ticket:{id}:shard:0 ~ shard:9 */
    private int shardCount;

    /**
     * Fallback 最大探测次数。
     * 文章建议 3 次：在「防少卖」与「额外 Redis 往返延迟」之间折中。
     */
    private int maxFallbackAttempts;

    @jakarta.annotation.PostConstruct
    public void init() {
        this.shardCount = properties.getStock().getShardCount();
        this.maxFallbackAttempts = properties.getStock().getMaxFallbackAttempts();
    }

    /**
     * 根据用户 ID 计算首选分片（静态 Hash 路由）。
     * <p>
     * 公式：{@code shardId = uid % shardCount}（使用 floorMod 避免负数）
     * <p>
     * <b>特点</b>：
     * <ul>
     *   <li>同一 uid 永远落在同一分片，重试时行为可预期</li>
     *   <li>真实流量下 uid 分布未必均匀，可能出现热点分片秒空、冷门分片囤积</li>
     *   <li>因此需要 Fallback + 全局 remain 哨兵（§四.3）</li>
     * </ul>
     *
     * @param userId 用户 ID
     * @return 分片编号 0 ~ shardCount-1
     */
    public int preferredShard(long userId) {
        return (int) (Math.floorMod(userId, shardCount));
    }

    /**
     * Fallback 时计算下一个待探测的分片。
     * <p>
     * 策略：从 preferred 的下一个分片开始，环形探测。
     * 例：shardCount=10, preferred=3 → 依次探测 4, 5, 6（最多 3 次）
     * <p>
     * <b>同一 orderNo 幂等</b>：Fallback 过程中若重复请求，应靠 orderNo 在 Lua 内防重复扣减。
     *
     * @param preferred 首选分片（已失败）
     * @param attempt   第几次 Fallback，从 1 开始
     * @return 下一个分片 ID；超过 maxFallbackAttempts 返回 -1 表示停止探测
     */
    public int nextShardForFallback(int preferred, int attempt) {
        if (attempt > maxFallbackAttempts) {
            return -1;
        }
        return (preferred + attempt) % shardCount;
    }

    public int getShardCount() {
        return shardCount;
    }

    public int getMaxFallbackAttempts() {
        return maxFallbackAttempts;
    }

    // =================================================================
    // Redis Key 命名规范（与 Lua 脚本、对账任务共用，禁止随意修改）
    // =================================================================

    /**
     * 全局剩余总量 Key —— 权威判断「全场是否还有票」。
     * <p>
     * 例：{@code ticket:10086:remain} = 1200
     * <p>
     * 预扣时 DECR，取消时 INCR；为 0 时才是真的全场售罄。
     * 文章 §四.3：宁可多维护这一个 Key，也要区分「分片空」和「全场空」。
     */
    public static String totalRemainKey(long ticketId) {
        return "ticket:" + ticketId + ":remain";
    }

    /**
     * 单个分片的库存 Key。
     * <p>
     * 例：{@code ticket:10086:shard:3} = 120
     */
    public static String shardStockKey(long ticketId, int shardId) {
        return "ticket:" + ticketId + ":shard:" + shardId;
    }

    /** 当前挂牌价（分），预扣时读取写入订单快照 */
    public static String priceKey(long ticketId) {
        return "ticket:" + ticketId + ":price";
    }

    /** 价格版本号，改价时递增，Token 验签依赖此值 */
    public static String priceVersionKey(long ticketId) {
        return "ticket:" + ticketId + ":price_version";
    }

    /**
     * 预扣上下文暂存 Key，Hash 结构。
     * <p>
     * 字段：shard_id, snapshot_price, price_version
     * <br>
     * 用途：MQ 消费者读快照、超时取消读 shardId 回补库存
     */
    public static String pendingOrderKey(String orderNo) {
        return "pending:" + orderNo;
    }

    /** MQ 创单消息已投递标记，防幂等重试重复发送 */
    public static String mqSentKey(String orderNo) {
        return "mq_sent:" + orderNo;
    }

    /** 取消回补幂等标记 */
    public static String cancelDoneKey(String orderNo) {
        return "cancel_done:" + orderNo;
    }

    /** 创单消费幂等标记 */
    public static String orderProcessedKey(String orderNo) {
        return "order_processed:" + orderNo;
    }

    /** Outbox 可靠投递记录（创单 + 延迟取消载荷） */
    public static String outboxKey(String orderNo) {
        return "outbox:" + orderNo;
    }

    /** 观演人场次去重 Key，Lua 预扣前 SETNX */
    public static String passengerKey(long ticketId, long passengerId) {
        return "passenger:" + ticketId + ":" + passengerId;
    }

    /**
     * 分片售罄标记（可选，与 JVM 本地缓存配合）。
     * 粒度必须是 ticketId + shardId，不能只有 ticketId。
     */
    public static String soldOutFlagKey(long ticketId, int shardId) {
        return "sold_out:" + ticketId + ":" + shardId;
    }

    /** 优惠券可用态（开发计划阶段 2：与票库存同 Lua 预扣） */
    public static String couponStateKey(long ticketId, long couponId) {
        return "ticket:" + ticketId + ":coupon:" + couponId;
    }

    /** 创单结果快照，短轮询只读此 Key（阶段 3） */
    public static String orderSnapshotKey(String orderNo) {
        return "order:snapshot:" + orderNo;
    }

    /** 模拟 RocketMQ 半消息本地状态（阶段 2） */
    public static String halfMessageKey(String orderNo) {
        return "mq:half:" + orderNo;
    }

    /** 支付流水分布式锁 */
    public static String paySerialLockKey(String paySerial) {
        return "lock:pay:serial:" + paySerial;
    }
}

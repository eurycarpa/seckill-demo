package com.blog.seckill.demo.cache;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

/**
 * JVM 本地售罄缓存 —— 在无网络 I/O 的情况下拦截已知无票的请求。
 * <p>
 * <b>对应博文章节</b>：§四.1「本地缓存售罄标记与自适应探测」。
 * <p>
 * <b>为什么需要这一层？</b>
 * 热点场次库存归零后，仍可能有几十万 QPS 持续涌入。
 * 每个请求都打 Redis 会打爆热点 Key 的单机网卡和 CPU。
 * 在 JVM 内存命中「已售罄」可直接返回，成本几乎为零。
 * <p>
 * <b>为什么不用 Redis Pub/Sub 广播售罄？</b>（方案1 的局限）
 * Pub/Sub 发送即遗忘，某 Pod GC 停顿或网络抖动错过广播后：
 * 要么持续穿透轰炸 Redis，要么永久显示售罄造成少卖。
 * 本方案用<strong>短 TTL 被动失效</strong>（3~5 秒），丢失广播后最多 3 秒自动回 Redis 对齐。
 */
@Component
public class SoldOutLocalCache {

    /**
     * 【已重构为 Caffeine】本地缓存存储结构，防止恶意票证 Key 轰炸造成内存溢出。
     * <p>
     * Key 格式：{@code ticketId:shardId}
     * Value：过期截止时间戳（毫秒），过期后自动视为未售罄。
     */
    private final Cache<String, Long> soldOutCache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(6, TimeUnit.SECONDS) // 设置 6s 物理自动失效，兜底防死数据
            .build();

    /** 基础售罄标记存活时间（毫秒） */
    private static final long BASE_TTL_MS = 3_000;

    /**
     * 判断某个分片是否被本地标记为售罄。
     * <p>
     * <b>注意</b>：返回 true 只代表「近期该分片扣减失败过」，不是权威库存状态。
     * 权威状态以 Redis remain 为准；本地标记过期后会重新问 Redis。
     *
     * @param ticketId 场次 ID
     * @param shardId  分片编号，-1 表示全场
     * @return true=本地认为售罄，可短路返回；false=未标记或已过期
     */
    public boolean isSoldOut(long ticketId, int shardId) {
        String key = cacheKey(ticketId, shardId);
        Long until = soldOutCache.getIfPresent(key);
        if (until == null) {
            return false; // 从未标记过
        }
        if (System.currentTimeMillis() > until) {
            // TTL 到期：被动失效，下次请求会穿透到 Redis 重新对齐
            // 这就是「自适应探测」—— 不依赖 Pub/Sub 强一致广播
            soldOutCache.invalidate(key);
            return false;
        }
        return true; // 仍在 TTL 窗口内，短路返回售罄
    }

    /**
     * 全场是否售罄（shardId = -1 的特殊标记）。
     * <p>
     * <b>何时设置？</b>仅当 Redis Lua 确认 {@code ticket:{id}:remain == 0} 时。
     * <b>错误做法</b>：某个分片空了就把全场标售罄 → 冷门分片的票被逻辑屏蔽（少卖）。
     */
    public boolean isGlobalSoldOut(long ticketId) {
        return isSoldOut(ticketId, -1);
    }

    /**
     * 标记某个分片短期售罄。
     * <p>
     * 调用时机：Redis 预扣返回「本分片库存为 0」且 Fallback 也失败后。
     * 不要在本分片空但 remain > 0 时调用 isGlobalSoldOut。
     *
     * @param ticketId 场次 ID
     * @param shardId  分片编号 0 ~ N-1
     */
    public void markShardSoldOut(long ticketId, int shardId) {
        // 【已引入随机抖动 TTL】加上 0~1000 毫秒随机抖动，防止所有 Pod 的售罄缓存同时失效，在同一瞬间发生 Redis 穿透风暴
        long jitter = ThreadLocalRandom.current().nextLong(1000);
        soldOutCache.put(cacheKey(ticketId, shardId), System.currentTimeMillis() + BASE_TTL_MS + jitter);
    }

    /**
     * 标记全场售罄。
     * <p>
     * 调用时机：Lua 预扣后 {@code remain == 0}，或通过 Pub/Sub 收到全场售罄广播。
     * 标记后所有分片的请求都可被 isGlobalSoldOut 短路。
     */
    public void markGlobalSoldOut(long ticketId) {
        long jitter = ThreadLocalRandom.current().nextLong(1000);
        soldOutCache.put(cacheKey(ticketId, -1), System.currentTimeMillis() + BASE_TTL_MS + jitter);
    }

    /**
     * 清除售罄标记。
     * <p>
     * 调用时机：
     * <ul>
     *   <li>超时取消回补库存后（§五/§六）</li>
     *   <li>死信补偿归还库存后（§六.2）</li>
     * </ul>
     * 清除后流量重新穿透到 Redis，与真实库存对齐。
     *
     * @param ticketId 场次 ID
     * @param shardId  回补的分片；同时清除全场标记，防止「有票却显示售罄」
     */
    public void clear(long ticketId, int shardId) {
        soldOutCache.invalidate(cacheKey(ticketId, shardId));
        soldOutCache.invalidate(cacheKey(ticketId, -1)); // 有回补说明全场可能又有票了
    }

    /** 构造缓存 Key：ticketId 与 shardId 用冒号拼接 */
    private String cacheKey(long ticketId, int shardId) {
        return ticketId + ":" + shardId;
    }
}

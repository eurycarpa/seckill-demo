package com.blog.seckill.demo.stock;

import java.util.ArrayList;
import java.util.List;

import com.blog.seckill.demo.model.DeductResult;
import com.blog.seckill.demo.redis.SeckillRedisClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Redis 库存预扣门面 —— 秒杀「不超卖」与「防少卖」的核心实现层。
 * <p>
 * <b>对应博文章节</b>：§四.2（Lua 原子扣减）、§四.3（全局剩余总量 + Fallback）、§四.4（预扣时读价格快照）。
 * <p>
 * 通过 {@link SeckillRedisClient}（Redisson {@code RScript}）执行 {@code resources/lua/deduct.lua} 与 {@code restore.lua}，
 * 不再使用 println 模拟。
 */
@Service
public class RedisStockService {

    private static final Logger log = LoggerFactory.getLogger(RedisStockService.class);

    @Autowired
    private ShardRouter shardRouter;
    @Autowired
    private SeckillRedisClient redis;

    /**
     * 预扣库存总入口：首选分片 → Fallback → 售罄 / Fallback 耗尽。
     */
    public DeductResult deduct(long ticketId, long userId, long passengerId, String orderNo, long priceVersion) {
        return deduct(ticketId, userId, passengerId, orderNo, priceVersion, null);
    }

    public DeductResult deduct(
            long ticketId, long userId, long passengerId, String orderNo, long priceVersion, Long couponId) {
        int preferred = shardRouter.preferredShard(userId);
        List<Integer> emptyShards = new ArrayList<>();

        DeductResult first = tryDeductShard(ticketId, preferred, passengerId, orderNo, priceVersion, couponId);
        if (first.isSuccess()) {
            return first;
        }
        if (first.isGlobalSoldOut()) {
            return first;
        }
        if (first.shouldFallback()) {
            emptyShards.add(preferred);
        } else {
            return first;
        }

        for (int attempt = 1; attempt <= shardRouter.getMaxFallbackAttempts(); attempt++) {
            int next = shardRouter.nextShardForFallback(preferred, attempt);
            if (next < 0) {
                break;
            }
            DeductResult fallback = tryDeductShard(ticketId, next, passengerId, orderNo, priceVersion, couponId);
            if (fallback.isSuccess()) {
                return DeductResult.fallbackSuccess(
                        fallback.getShardId(),
                        fallback.getSnapshotPrice(),
                        fallback.getPriceVersion());
            }
            if (fallback.isGlobalSoldOut()) {
                return fallback;
            }
            if (fallback.shouldFallback()) {
                emptyShards.add(next);
            } else {
                return fallback;
            }
        }

        return DeductResult.fallbackExhausted(emptyShards);
    }

    /**
     * 对单个分片执行 deduct.lua。
     * <p>
     * KEYS 顺序必须与 Lua 脚本一致：remain, shard, price, version, pending。
     */
    private DeductResult tryDeductShard(
            long ticketId, int shardId, long passengerId, String orderNo, long priceVersion, Long couponId) {
        String couponKey = "";
        String couponArg = "";
        if (couponId != null && couponId > 0) {
            couponKey = ShardRouter.couponStateKey(ticketId, couponId);
            couponArg = String.valueOf(couponId);
        }
        List<Long> result = redis.executeDeduct(
                ShardRouter.totalRemainKey(ticketId),
                ShardRouter.shardStockKey(ticketId, shardId),
                ShardRouter.priceKey(ticketId),
                ShardRouter.priceVersionKey(ticketId),
                ShardRouter.pendingOrderKey(orderNo),
                ShardRouter.cancelDoneKey(orderNo),
                ShardRouter.passengerKey(ticketId, passengerId),
                couponKey,
                orderNo,
                shardId,
                priceVersion,
                passengerId,
                ticketId,
                couponArg);

        long code = result.get(0);
        int retShard = result.get(1).intValue();
        long price = result.get(2);
        long version = result.get(3);

        if (code == 1 && result.size() >= 6) {
            long remain = result.get(4);
            long shardStock = result.get(5);
            log.debug("[Redis] Lua 预扣成功 ticket={} shard={} orderNo={} → code={} (全局剩余={}, 本分片剩余={})",
                    ticketId, shardId, orderNo, code, remain, shardStock);
        } else {
            log.debug("[Redis] Lua 预扣 ticket={} shard={} orderNo={} → code={}",
                    ticketId, shardId, orderNo, code);
        }

        return DeductResult.fromLua(code, retShard, price, version);
    }

    /**
     * 超时取消 / 死信补偿：原子 INCRBY 分片 + INCR remain + DEL pending。
     * 同一 orderNo 通过 cancel_done Key 保证幂等。
     *
     * @return 1=本次已回补，0=此前已回补，-1=pending 缺失无法回补
     */
    public int restoreStock(long ticketId, int shardId, String orderNo) {
        String cancelDoneKey = ShardRouter.cancelDoneKey(orderNo);
        long restored = redis.executeRestore(
                ShardRouter.totalRemainKey(ticketId),
                ShardRouter.shardStockKey(ticketId, shardId),
                ShardRouter.pendingOrderKey(orderNo),
                cancelDoneKey);

        log.debug("[Redis] 回补库存 ticket={} shard={} orderNo={} result={}",
                ticketId, shardId, orderNo, restored);

        if (restored == -1) {
            log.warn("[Redis] pending 缺失，无法回补 orderNo={}（可能 TTL 过期，请触发对账）", orderNo);
        }
        return (int) restored;
    }
}

package com.blog.seckill.demo.price;

import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.ShardRouter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 价格版本与快照服务 —— 改价场景下的一致性协调。
 */
@Service
public class PriceSnapshotService {

    private static final Logger log = LoggerFactory.getLogger(PriceSnapshotService.class);

    @Autowired
    private SeckillRedisClient redis;

    public long currentVersion(long ticketId) {
        try {
            return redis.getLong(ShardRouter.priceVersionKey(ticketId), 1L);
        } catch (Exception e) {
            log.warn("[Price] 读取 Redis 价格版本失败，降级使用默认版本 1L", e);
            return 1L;
        }
    }

    public long currentPrice(long ticketId) {
        try {
            return redis.getLong(ShardRouter.priceKey(ticketId), 10000L);
        } catch (Exception e) {
            log.warn("[Price] 读取 Redis 价格失败，降级使用默认值 10000分", e);
            return 10000L;
        }
    }

    /**
     * 运营改价：Lua CAS 原子递增 version 并写入 price。
     *
     * @return 新版本号；冲突时返回 -1
     */
    public long updatePrice(long ticketId, long newPrice, long expectedVersion) {
        long newVersion = redis.executeUpdatePrice(ticketId, newPrice, expectedVersion);
        if (newVersion < 0) {
            log.warn("[Redis] 改价 CAS 失败 ticket={} expectedVersion={}", ticketId, expectedVersion);
            return -1L;
        }
        log.info("[Redis] 改价 ticket={} newPrice={}分 version={}", ticketId, newPrice, newVersion);
        return newVersion;
    }
}

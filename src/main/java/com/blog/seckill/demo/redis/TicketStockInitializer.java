package com.blog.seckill.demo.redis;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.stock.ShardRouter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Demo / 压测前初始化 Redis 中的场次库存与价格。
 * <p>
 * 将总库存均分到 N 个分片，并写入全局 remain 哨兵（§四.3）。
 */
@Service
public class TicketStockInitializer {

    private static final Logger log = LoggerFactory.getLogger(TicketStockInitializer.class);

    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private ShardRouter shardRouter;

    /**
     * 写入场次初始数据（会覆盖已有 Key，仅 Demo / 管理接口使用）。
     */
    public void seed(long ticketId, int totalStock, long priceCent, long priceVersion) {
        int shardCount = shardRouter.getShardCount();
        int perShard = totalStock / shardCount;
        int remainder = totalStock % shardCount;

        redis.setString(ShardRouter.totalRemainKey(ticketId), String.valueOf(totalStock));
        redis.setString(ShardRouter.priceKey(ticketId), String.valueOf(priceCent));
        redis.setString(ShardRouter.priceVersionKey(ticketId), String.valueOf(priceVersion));

        for (int i = 0; i < shardCount; i++) {
            int stock = perShard + (i < remainder ? 1 : 0);
            redis.setString(ShardRouter.shardStockKey(ticketId, i), String.valueOf(stock));
        }

        log.info("[Redis] 初始化场次 ticket={} 总库存={} 分片数={} 价格={}分 version={}",
                ticketId, totalStock, shardCount, priceCent, priceVersion);
    }

    /** 写入演示优惠券 AVAILABLE 状态（阶段 2 双重预扣） */
    public void seedDemoCoupon(long ticketId, long couponId) {
        redis.setString(ShardRouter.couponStateKey(ticketId, couponId), "AVAILABLE");
        log.info("[Redis] 初始化优惠券 ticket={} couponId={}", ticketId, couponId);
    }

    /** 按 application.yml 中 demo 配置写入默认场次 */
    public void seedDemoTicket(SeckillProperties properties) {
        SeckillProperties.Demo demo = properties.getDemo();
        seed(demo.getTicketId(), demo.getTotalStock(), demo.getPriceCent(), demo.getPriceVersion());
        seedDemoCoupon(demo.getTicketId(), demo.getDemoCouponId());
    }
}

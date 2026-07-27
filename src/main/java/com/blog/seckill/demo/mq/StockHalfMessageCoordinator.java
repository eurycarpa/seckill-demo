package com.blog.seckill.demo.mq;

import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.ShardRouter;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 模拟 RocketMQ 事务消息半消息（开发计划阶段 2）：预扣前 PREPARE，成功后 COMMIT 再入 Outbox。
 */
@Component
public class StockHalfMessageCoordinator {

    private static final int HALF_TTL_SECONDS = 3600;

    @Autowired
    private SeckillRedisClient redis;

    public void prepare(String orderNo) {
        redis.setIfAbsent(ShardRouter.halfMessageKey(orderNo), "PREPARED", HALF_TTL_SECONDS);
    }

    public void commit(String orderNo) {
        redis.setString(ShardRouter.halfMessageKey(orderNo), "COMMITTED");
        redis.expire(ShardRouter.halfMessageKey(orderNo), HALF_TTL_SECONDS);
    }

    public void rollback(String orderNo) {
        redis.del(ShardRouter.halfMessageKey(orderNo));
    }

    /** 事务回查：pending 存在则 Commit，否则 Rollback */
    public String checkLocalTransaction(String orderNo) {
        if (redis.hashGetAll(ShardRouter.pendingOrderKey(orderNo)).isEmpty()) {
            rollback(orderNo);
            return "ROLLBACK";
        }
        commit(orderNo);
        return "COMMIT";
    }
}

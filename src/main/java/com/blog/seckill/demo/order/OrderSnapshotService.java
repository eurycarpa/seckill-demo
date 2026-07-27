package com.blog.seckill.demo.order;

import java.util.HashMap;
import java.util.Map;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.ShardRouter;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 订单结果 Redis 快照（阶段 3）：短轮询只读，禁止穿透 MySQL。
 */
@Service
public class OrderSnapshotService {

    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private SeckillProperties properties;

    public void writeQueued(String orderNo) {
        write(orderNo, "QUEUING", null);
    }

    public void writeSuccess(String orderNo) {
        write(orderNo, "SUCCESS", null);
    }

    public void writePaid(String orderNo) {
        write(orderNo, "PAID", null);
    }

    public void writeFailed(String orderNo, String reason) {
        write(orderNo, "FAILED", reason);
    }

    public Map<String, String> readSnapshot(String orderNo) {
        Map<String, String> map = redis.hashGetAll(ShardRouter.orderSnapshotKey(orderNo));
        if (map.isEmpty()) {
            return Map.of("status", "QUEUING", "message", "排队中");
        }
        return map;
    }

    private void write(String orderNo, String status, String message) {
        Map<String, String> map = new HashMap<>();
        map.put("status", status);
        map.put("updatedAt", String.valueOf(System.currentTimeMillis()));
        if (message != null) {
            map.put("message", message);
        }
        String key = ShardRouter.orderSnapshotKey(orderNo);
        redis.hashPutAll(key, map);
        redis.expire(key, properties.getOrder().getSnapshotTtlSeconds());
    }
}

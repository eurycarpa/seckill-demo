package com.blog.seckill.demo.api;

import java.util.Map;

import com.blog.seckill.demo.price.PriceSnapshotService;
import com.blog.seckill.demo.redis.TicketStockInitializer;
import com.blog.seckill.demo.stock.ShardRouter;
import com.blog.seckill.demo.redis.SeckillRedisClient;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理接口：初始化场次库存、查询 Redis 快照（仅 Demo / 本地开发）。
 */
@RestController
@RequestMapping("/api/admin")
public class TicketAdminController {

    @Autowired
    private TicketStockInitializer stockInitializer;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private ShardRouter shardRouter;
    @Autowired
    private PriceSnapshotService priceSnapshotService;

    @PostMapping("/tickets/{ticketId}/seed")
    public Map<String, Object> seed(
            @PathVariable long ticketId,
            @RequestBody SeedRequest req) {
        stockInitializer.seed(ticketId, req.totalStock(), req.priceCent(), req.priceVersion());
        return Map.of(
                "ticketId", ticketId,
                "totalStock", req.totalStock(),
                "priceCent", req.priceCent(),
                "priceVersion", req.priceVersion(),
                "message", "库存已初始化");
    }

    @PostMapping("/tickets/{ticketId}/snapshot")
    public Map<String, Object> snapshot(@PathVariable long ticketId) {
        long remain = redis.getLong(ShardRouter.totalRemainKey(ticketId), 0);
        long price = redis.getLong(ShardRouter.priceKey(ticketId), 0);
        long version = priceSnapshotService.currentVersion(ticketId);
        return Map.of(
                "ticketId", ticketId,
                "remain", remain,
                "priceCent", price,
                "priceVersion", version,
                "shardCount", shardRouter.getShardCount());
    }

    public record SeedRequest(int totalStock, long priceCent, long priceVersion) {
    }
}

package com.blog.seckill.demo.config;

import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.redis.TicketStockInitializer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 启动时探测 Redis 连通性，并按配置自动写入 Demo 场次库存。
 */
@Component
@Order(0)
public class StartupInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupInitializer.class);

    @Autowired
    private SeckillProperties properties;
    @Autowired
    private SeckillRedisClient redis;
    @Autowired
    private TicketStockInitializer stockInitializer;

    @Override
    public void run(ApplicationArguments args) {
        redis.ping();
        log.info("[启动] Redis 连接成功: {}:{}", properties.getRedis().getHost(), properties.getRedis().getPort());

        if (properties.getDemo().isAutoSeed()) {
            stockInitializer.seedDemoTicket(properties);
        }
    }
}

package com.blog.seckill.demo.api;

import java.util.Map;

import com.blog.seckill.demo.redis.SeckillRedisClient;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class HealthController {

    @Autowired
    private SeckillRedisClient redis;

    @GetMapping("/health")
    public Map<String, Object> health() {
        redis.ping();
        return Map.of("status", "UP", "redis", "OK");
    }
}

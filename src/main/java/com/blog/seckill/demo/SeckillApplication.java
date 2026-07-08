package com.blog.seckill.demo;

import com.blog.seckill.demo.config.SeckillProperties;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 秒杀系统 Spring Boot 入口。
 * <p>
 * 默认启动 Web 服务（{@code POST /api/buy} 等），可通过 {@code application.yml} 开启 Demo 时序演示。
 */
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(SeckillProperties.class)
public class SeckillApplication {

    public static void main(String[] args) {
        SpringApplication.run(SeckillApplication.class, args);
    }
}

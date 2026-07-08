package com.blog.seckill.demo.api;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务器时间同步（§二 按钮防抖与倒计时校准）。
 * <p>
 * 也可由网关在任意 API 响应头注入 {@code Date}，前端读响应头即可。
 */
@RestController
@RequestMapping("/api")
public class TimeSyncController {

    @GetMapping("/time")
    public Map<String, Object> serverTime() {
        return Map.of("serverTime", System.currentTimeMillis());
    }
}

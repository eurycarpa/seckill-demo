package com.blog.seckill.demo.api;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * SSE 出票推送（§五.1 方案2：SSE 主推 + 轮询降级）。
 */
@RestController
@RequestMapping("/api/order")
public class SseStreamController {

    @Autowired
    private SseNotifier sseNotifier;

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam String requestId) {
        return sseNotifier.register(requestId);
    }
}

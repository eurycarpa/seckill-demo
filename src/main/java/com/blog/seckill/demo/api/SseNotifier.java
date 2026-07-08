package com.blog.seckill.demo.api;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 本 Pod 内 SSE 连接注册表（§五.1）。
 * <p>
 * 示例代码简化：创单成功后由 {@link com.blog.seckill.demo.mq.OrderMessageConsumer} 直接 push，
 * 生产环境应配合 Redis Pub/Sub 跨 Pod 路由。
 */
@Component
public class SseNotifier {

    private final ConcurrentHashMap<String, SseEmitter> emitters = new ConcurrentHashMap<>();

    public SseEmitter register(String requestId) {
        SseEmitter emitter = new SseEmitter(30_000L);
        emitters.put(requestId, emitter);
        emitter.onCompletion(() -> emitters.remove(requestId));
        emitter.onTimeout(() -> emitters.remove(requestId));
        emitter.onError(ex -> emitters.remove(requestId));
        return emitter;
    }

    public void push(String requestId, String status) {
        SseEmitter emitter = emitters.get(requestId);
        if (emitter == null) {
            return;
        }
        try {
            emitter.send(SseEmitter.event()
                    .name("order")
                    .data(requestId + ":" + status));
            emitter.complete();
        } catch (IOException e) {
            emitters.remove(requestId);
        }
    }

    public int activeConnections() {
        return emitters.size();
    }
}

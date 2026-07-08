package com.blog.seckill.demo.api;

/**
 * SSE 出票推送接口说明（§五.1 方案2：SSE 主推 + 轮询降级）。
 * <p>
 * <b>部署在 seckill-service Pod 内</b>，经 Nginx → Gateway 路由 {@code /api/order/stream} 访问。
 * <p>
 * <b>完整交互时序</b>：
 * <pre>
 *   1. POST /api/buy 返回 { status: QUEUING, requestId: "ORD-xxx" }
 *   2. 前端 new EventSource("/api/order/stream?requestId=ORD-xxx")
 *   3. Pod 注册 requestId → SseEmitter（本地 Map）
 *   4. Pod 在 Redis 记录 requestId → podId（TTL 30s，供 Pub/Sub 路由）
 *   5. MQ 消费者落库成功 → Redis Pub/Sub 发布 { requestId, status, orderNo }
 *   6. 各 Pod 订阅频道，仅持有该 requestId Emitter 的 Pod 执行 send()
 *   7. 前端 onmessage 收到事件 → 关闭 Loading
 *   8. onerror / 超时 → 降频轮询 GET /api/order/status?requestId=xxx
 * </pre>
 * <p>
 * <b>生产示例代码代码示意</b>：
 * <pre>{@code
 * @GetMapping(value = "/api/order/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
 * public SseEmitter stream(@RequestParam String requestId,
 *                          @RequestHeader("X-User-Id") long userId) {
 *     SseEmitter emitter = new SseEmitter(30_000L);
 *     sseRegistry.register(requestId, userId, emitter);
 *     redis.opsForValue().set("sse:route:" + requestId, podId, 30, TimeUnit.SECONDS);
 *     emitter.onCompletion(() -> sseRegistry.remove(requestId));
 *     return emitter;
 * }
 * }</pre>
 * <p>
 * <b>Gateway + Nginx 必须配置</b>（否则 SSE 卡住不推送）：
 * <ul>
 *   <li>Nginx：{@code proxy_buffering off;}（见 infrastructure/nginx-seckill.conf.example）</li>
 *   <li>Gateway：{@code response-timeout: 60s}（见 gateway/application-gateway.yml.example）</li>
 * </ul>
 * <p>
 * <b>为何不选 WebSocket</b>（§五.1）：出票只需服务端→客户端单向推送，SSE 基于 HTTP 穿透代理更简单。
 */
public final class SseStreamControllerNotes {

    private SseStreamControllerNotes() {
    }
}

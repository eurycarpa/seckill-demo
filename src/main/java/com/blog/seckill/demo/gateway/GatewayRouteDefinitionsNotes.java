package com.blog.seckill.demo.gateway;

/**
 * Spring Cloud Gateway 路由定义说明。
 * <p>
 * <b>对应博文章节</b>：§二（动态 API 路由）、§五.1（SSE 路由特殊配置）。
 * <p>
 * 生产配置见 {@code gateway/application-gateway.yml.example}。
 * 本类用 Java 注释描述每条路由的职责和注意事项。
 */
public final class GatewayRouteDefinitionsNotes {

    private GatewayRouteDefinitionsNotes() {
    }

    /*
     * ========== 路由 1：抢票接口（核心写路径）==========
     *
     * 路径：POST /api/buy
     * 目标：lb://seckill-service（通过 Nacos/Eureka 负载到多个 Pod）
     *
     * 过滤器链（顺序重要）：
     *   1. SeckillTokenGlobalFilter     — HMAC 验签（§二）
     *   2. RequestRateLimiter（可选）    — Gateway 级 Redis 限流，按 IP 或 uid
     *   3. SentinelGatewayFilter（可选）   — Gateway Sentinel 路由级 QPS（见 GatewaySentinelConfigNotes）
     *   4. StripPrefix / 透传 Header     — 注入 X-Gateway-Token-Verified
     *
     * 不应在此路由做：库存扣减、MQ 投递（都在 Pod 内）
     *
     * ========== 路由 2：SSE 出票结果推送（§五.1）==========
     *
     * 路径：GET /api/order/stream?requestId=xxx
     * 目标：lb://seckill-service
     *
     * 【特殊配置 — 必须，否则 SSE 不工作】
     *   - Nginx：proxy_buffering off; proxy_cache off;
     *   - Nginx：proxy_read_timeout 60s;（排队窗口如 30s，要大于最长等待）
     *   - Gateway：spring.cloud.gateway.httpclient.response-timeout 足够长
     *   - 不要对 SSE 路径做 response 缓存
     *
     * 【限流】可对 /api/order/stream 单独限流；超限用户走轮询降级（§五.1）
     *
     * ========== 路由 3：服务器时间同步（§二 倒计时校准）==========
     *
     * 路径：GET /api/time
     * 目标：lb://seckill-service 或任意可访问实例
     *
     * 返回：{ "serverTime": 1712345678901 }
     * 前端：diffTime = serverTime - localClientTime + RTT/2
     * 无需 Token 验签（页面初始化时就要调）
     *
     * 也可由网关在响应头统一注入 Date（§二）：
     *   response.headers.add("Date", Instant.now().toString());
     *
     * ========== 路由 4：订单状态轮询（§五.1 降级兜底）==========
     *
     * 路径：GET /api/order/status?requestId=xxx
     * 目标：lb://seckill-service
     * SSE 断线后降频轮询（2s → 4s 退避）
     *
     * ========== 路由 5：场次详情（读多，可缓存）==========
     *
     * 路径：GET /api/ticket/detail/{id}
     * 可配本地缓存 / CDN 短 TTL；返回 price + price_version（§四.4 展示层最终一致）
     *
     * ========== 不应经过 Gateway 的流量 ==========
     *
     * - 秒杀页 HTML/JS/CSS/图片 → CDN（§二 动静分离）
     * - 不要暴露静态 /api/buy 给 CDN 缓存
     */
}

package com.blog.seckill.demo.infrastructure;

/**
 * 监控与可观测性说明（§七）。
 * <p>
 * <b>技术栈</b>：Prometheus + Grafana + SkyWalking（文章原文）。
 * <p>
 * <b>宏观流量漏斗指标</b>（§七.1，观察流量在哪一层被挡住）：
 * <pre>
 *   CDN 回源率
 *        ↓
 *   Nginx 429 拦截率（limit_req）
 *        ↓
 *   Gateway 403 Token 拒绝率 / 429 Sentinel 限流率
 *        ↓
 *   Pod JVM 售罄短路命中率（Caffeine）
 *        ↓
 *   Redis 击穿率（本地未命中且打到 Redis 的比例）
 *        ↓
 *   MQ 投递成功率
 *        ↓
 *   DB 落库率（有效订单数 / 预扣成功数）
 * </pre>
 * <p>
 * <b>告警阈值建议</b>：
 * <ul>
 *   <li>DB 落库率 &lt; 99% → MQ/DB 异常</li>
 *   <li>对账公式破功 → 立即 P0（见 reconcile/StockReconcileJob）</li>
 *   <li>Pod Full GC 停顿 &gt; 200ms → 关注 Sentinel 预热是否生效</li>
 * </ul>
 */
public final class MonitoringNotes {

    private MonitoringNotes() {
    }
}

package com.blog.seckill.demo.gateway;

/**
 * Gateway 层 Sentinel 配置说明 —— 与 Pod 层 Sentinel 的区别。
 * <p>
 * <b>对应博文章节</b>：§三.3（Sentinel 动态防护）、§一（漏斗模型）。
 * <p>
 * <b>Sentinel 可以部署在两个位置，职责不同，不重复</b>：
 * <table border="1">
 *   <tr><th>位置</th><th>依赖</th><th>保护对象</th><th>典型规则</th></tr>
 *   <tr>
 *     <td><b>Gateway Sentinel</b></td>
 *     <td>spring-cloud-alibaba-sentinel-gateway</td>
 *     <td>整个 seckill-service 集群入口</td>
 *     <td>路由 /api/buy 集群总 QPS 上限；快速失败</td>
 *   </tr>
 *   <tr>
 *     <td><b>Pod Sentinel</b></td>
 *     <td>spring-cloud-starter-alibaba-sentinel + @SentinelResource</td>
 *     <td>单个 JVM 实例</td>
 *     <td>资源 seckillBuy 预热排队；应对 GC 冷启动（§三.3）</td>
 *   </tr>
 * </table>
 * <p>
 * <b>为什么 Pod 层还要 Sentinel？</b>
 * Gateway 限的是「进集群的流量」，无法感知某个 Pod 正在 Full GC。
 * Pod 层预热排队在单机 RT 飙升 / GC 恢复时缓开放行，是文章 §三.3 的重点。
 * <p>
 * <b>配置入口</b>：
 * <ul>
 *   <li>Gateway：Sentinel Dashboard → 「网关流控规则」或 Nacos gateway-flow-rules</li>
 *   <li>Pod：Sentinel Dashboard → 「流控规则」resource=seckillBuy，或 Nacos flow-rules</li>
 * </ul>
 */
public final class GatewaySentinelConfigNotes {

    private GatewaySentinelConfigNotes() {
    }

    /*
     * ========== Gateway Sentinel 示例（Nacos 或代码）==========
     *
     * // 资源名 = 路由 ID 或 API 分组名
     * GatewayFlowRule rule = new GatewayFlowRule("seckill_buy_route");
     * rule.setCount(50000);           // 集群入口：每秒最多 5 万请求进 seckill-service
     * rule.setIntervalSec(1);
     * rule.setControlBehavior(RuleConstant.CONTROL_BEHAVIOR_DEFAULT); // 入口通常快速失败即可
     *
     * // 预热排队更适合放在 Pod 层（贴近 JVM/GC），Gateway 层一般用快速失败挡洪峰
     *
     * ========== application.yml 启用 Gateway Sentinel ==========
     *
     * spring:
     *   cloud:
     *     sentinel:
     *       transport:
     *         dashboard: sentinel-dashboard:8080
     *     gateway:
     *       enabled: true
     *
     * ========== 与 Nginx limit_req 的三层限流分工 ==========
     *
     * Nginx limit_req：单 IP 10r/s（§三.2，防单点刷子）
     * Gateway Sentinel：路由级集群入口总 QPS（防整体过载）
     * Pod Sentinel：单机 seckillBuy 预热排队（防 GC 后二次压垮）
     *
     * 三层递增细化，不是重复配置同一阈值。
     */
}

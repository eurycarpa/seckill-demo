package com.blog.seckill.demo.config;

/**
 * Sentinel 限流配置说明 —— <b>Gateway 层 + Pod 层</b> 双层部署。
 * <p>
 * <b>对应博文章节</b>：§三.3「业务层 Sentinel 动态防护」。
 * <p>
 * <b>「Sentinel 在哪？」—— 两个地方，职责不同</b>：
 * <pre>
 *   用户请求
 *        ↓
 *   Nginx limit_req（非 Sentinel，§三.2）
 *        ↓
 *   ┌─ Gateway Sentinel ─┐  路由级，集群入口总 QPS，快速失败挡洪峰
 *   │  gateway/GatewaySentinelConfigNotes.java
 *        ↓
 *   seckill-service Pod
 *        ↓
 *   ┌─ Pod Sentinel ─────┐  方法级 seckillBuy，预热排队应对 GC（§三.3 重点）
 *   │  本文件 + @SentinelResource
 *        ↓
 *   SeckillController.buy()
 * </pre>
 * <p>
 * <b>预热排队主要配在 Pod 层</b>：因为 GC 停顿是单机 JVM 现象，Gateway 感知不到。
 * <p>
 * <b>⚠️ 不是秒杀页面上的功能</b>，是 Sentinel 组件 + Dashboard / Nacos 规则配置。
 */
public final class SentinelConfigNotes {

    private SentinelConfigNotes() {
    }

    /*
     * ========== Pod 层：@SentinelResource + 预热排队（§三.3 原文重点）==========
     *
     * 依赖：
     *   spring-cloud-starter-alibaba-sentinel
     *   spring-cloud-starter-alibaba-sentinel-datasource-nacos（规则持久化）
     *
     * FlowRule rule = new FlowRule();
     * rule.setResource("seckillBuy");              // 与注解 value 一致
     * rule.setGrade(RuleConstant.FLOW_GRADE_QPS);
     * rule.setCount(100);                           // 单机稳定后 QPS 上限（§九：单 Pod 3000~5000）
     *
     * // 文章「预热排队」= 预热 + 排队二合一
     * rule.setControlBehavior(RuleConstant.CONTROL_BEHAVIOR_WARM_UP_RATE_LIMITER);
     * rule.setWarmUpPeriodSec(10);                  // 10 秒内从 count/3 爬到 count
     * rule.setMaxQueueingTimeMs(500);               // 排队超 500ms 则失败
     *
     * FlowRuleManager.loadRules(Collections.singletonList(rule));
     *
     * // SeckillController 或 Service 上：
     * @SentinelResource(value = "seckillBuy", blockHandler = "buyBlockHandler")
     * public BuyResult buy(BuyRequest req) { ... }
     *
     * public BuyResult buyBlockHandler(BuyRequest req, BlockException ex) {
     *     return BuyResult.rejected("系统繁忙，请稍后重试");
     * }
     *
     * // 系统自适应保护（可选，§三.3 CPU/RT 超阈值快速失败）：
     * SystemRule systemRule = new SystemRule();
     * systemRule.setHighestSystemLoad(10);
     * systemRule.setAvgRt(500);
     * SystemRuleManager.loadRules(Collections.singletonList(systemRule));
     *
     * ========== Gateway 层 Sentinel（入口兜底）==========
     *
     * 见 gateway/GatewaySentinelConfigNotes.java
     * 资源名 = 路由 ID（如 seckill_buy_route），通常用快速失败，不用预热排队
     *
     * ========== 三层限流分工总结 ==========
     *
     * | 层级            | 手段                    | 防什么              |
     * |-----------------|-------------------------|---------------------|
     * | Nginx           | limit_req 漏桶          | 单 IP 刷子（§三.2） |
     * | Gateway Sentinel| 路由级 QPS              | 集群入口过载        |
     * | Pod Sentinel    | seckillBuy 预热排队     | 单机 GC 后二次压垮  |
     *
     * ========== Dashboard 配置入口 ==========
     *
     * - 「流控规则」→ Pod 资源 seckillBuy（预热/排队/快速失败）
     * - 「网关流控规则」→ 路由 seckill_buy_route
     * - 下拉框通常只有 快速失败 / Warm Up / 匀速排队 三项
     * - 二合一预热排队（controlBehavior=3）常通过 Nacos JSON 或代码配置
     */
}

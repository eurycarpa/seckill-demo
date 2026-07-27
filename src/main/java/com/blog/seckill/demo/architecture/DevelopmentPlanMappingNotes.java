package com.blog.seckill.demo.architecture;

/**
 * 与博文《分布式资金与购票业务系统架构开发计划》的代码对照（单进程多模块，便于本地跑通）。
 * <p>
 * 生产环境可拆为独立 Spring Boot 应用并接入 Nacos / RocketMQ 物理集群；本示例用包名模拟边界：
 * <ul>
 *   <li>{@code gateway.*} — 阶段 1：Token / Attestation（独立 Gateway 工程见 gateway/ 示例）</li>
 *   <li>{@code stock.*} + {@code mq.StockHalfMessageCoordinator} — 阶段 2：Lua 双重预扣 + 半消息语义</li>
 *   <li>{@code order.*} + {@code coupon.*} + {@code api.OrderStatusController} — 阶段 3：创单、TCC、快照查询</li>
 *   <li>{@code payment.*} + {@code point.*} — 阶段 4：支付流水锁 + 积分 Outbox</li>
 *   <li>{@code reconcile.*} + {@code infrastructure.MonitoringNotes} — 阶段 5：对账自愈与可观测说明</li>
 * </ul>
 */
public final class DevelopmentPlanMappingNotes {

    private DevelopmentPlanMappingNotes() {
    }
}

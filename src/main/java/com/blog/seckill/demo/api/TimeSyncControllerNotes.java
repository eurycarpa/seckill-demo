package com.blog.seckill.demo.api;

/**
 * 服务器时间同步接口说明（§二 按钮防抖与倒计时校准）。
 * <p>
 * <b>为什么需要？</b>客户端系统时间不可信，倒计时必须对齐服务端时钟。
 * <p>
 * <b>前端计算</b>：
 * <pre>
 *   const t0 = Date.now();
 *   const resp = await fetch('/api/time');
 *   const t1 = Date.now();
 *   const { serverTime } = await resp.json();
 *   const rtt = t1 - t0;
 *   const diffTime = serverTime - t1 + rtt / 2;
 *   // 此后：new Date(Date.now() + diffTime)
 * </pre>
 * <p>
 * <b>也可由网关在任意 API 响应头注入 Date</b>（§二）：
 * {@code response.headers.add("Date", ...)}，前端读响应头即可，无需单独接口。
 * <p>
 * <b>后端集群</b>：所有节点 NTP/Chrony 毫秒级同步（§二），否则 Token 分钟窗校验会误杀。
 * <p>
 * <b>Gateway 路由</b>：白名单，无需 Token 验签（页面初始化就要调）。
 */
public final class TimeSyncControllerNotes {

    private TimeSyncControllerNotes() {
    }

    /*
     * @GetMapping("/api/time")
     * public Map<String, Object> serverTime() {
     *     return Map.of("serverTime", System.currentTimeMillis());
     * }
     */
}

package com.blog.seckill.demo.api;

/**
 * 支付回调接口说明（§四.4 快照价校验 + §五.3 与超时取消竞态）。
 * <p>
 * <b>部署在 seckill-service Pod 或独立 order-service</b>，由支付渠道异步回调，不经秒杀主链路。
 * <p>
 * <b>核心规则</b>：
 * <ul>
 *   <li>校验 {@code callbackAmount == order.snapshot_price}，禁止读商品表实时价</li>
 *   <li>{@code UPDATE status='PAID' WHERE status='UNPAID'} 乐观锁，与超时取消互斥</li>
 *   <li>影响行数=0 说明已取消或已支付，幂等 ACK 支付渠道通知</li>
 * </ul>
 * <p>
 * <b>Gateway 路由</b>：通常单独路由 {@code /api/payment/callback/**}，用支付渠道签名校验，非 HMAC Token。
 */
public final class PaymentCallbackControllerNotes {

    private PaymentCallbackControllerNotes() {
    }

    /*
     * @PostMapping("/api/payment/callback/wechat")
     * public String onWechatCallback(@RequestBody String xml) {
     *     // 1. 验签（微信支付签名，非秒杀 Token）
     *     // 2. 解析 orderNo、amount
     *     // 3. orderService.markPaid(orderNo, amount, order.getSnapshotPrice())
     *     // 4. 返回 SUCCESS 给支付渠道
     * }
     */
}

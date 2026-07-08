package com.blog.seckill.demo.api;

import java.util.Map;

import com.blog.seckill.demo.order.OrderService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 支付回调（§四.4 快照价校验 + §五.3 与超时取消竞态）。
 * <p>
 * 示例代码简化：JSON 体携带 orderNo / amount / snapshotPrice，生产环境应替换为支付渠道签名校验。
 * <p>
 * 回调成功后仅更新 DB 为 PAID，不删除 Redis pending（设计说明见 README）。
 */
@RestController
@RequestMapping("/api/payment")
public class PaymentCallbackController {

    @Autowired
    private OrderService orderService;

    @PostMapping("/callback")
    public Map<String, Object> onCallback(@RequestBody PaymentCallbackRequest req) {
        boolean paid = orderService.markPaid(req.orderNo(), req.amount(), req.snapshotPrice());
        return Map.of(
                "orderNo", req.orderNo(),
                "paid", paid,
                "message", paid ? "支付成功" : "订单已取消/已支付或金额不符");
    }

    public record PaymentCallbackRequest(String orderNo, long amount, long snapshotPrice) {
    }
}

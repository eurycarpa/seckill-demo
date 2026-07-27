package com.blog.seckill.demo.payment;

import com.blog.seckill.demo.order.OrderService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 支付回调（阶段 4）：委托 {@link PaymentService}。
 */
@RestController
@RequestMapping("/api/payment")
public class PaymentCallbackController {

    @Autowired
    private PaymentService paymentService;

    @PostMapping("/callback")
    public Map<String, Object> onCallback(@RequestBody PaymentCallbackRequest req) {
        String channel = req.channel() == null || req.channel().isBlank() ? "MOCK" : req.channel();
        boolean paid = paymentService.handleCallback(
                req.orderNo(), req.amount(), req.snapshotPrice(), channel);
        return Map.of(
                "orderNo", req.orderNo(),
                "paid", paid,
                "message", paid ? "支付成功" : "订单已取消/已支付或金额不符");
    }

    public record PaymentCallbackRequest(String orderNo, long amount, long snapshotPrice, String channel) {
    }
}

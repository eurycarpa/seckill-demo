package com.blog.seckill.demo.reconcile;

import java.util.List;

import com.blog.seckill.demo.order.OrderEntity;
import com.blog.seckill.demo.order.OrderRepository;
import com.blog.seckill.demo.order.OrderService;
import com.blog.seckill.demo.payment.PaymentRecordRepository;
import com.blog.seckill.demo.payment.PaymentStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * T+1 单边账自愈（阶段 5 示例）：第三方已扣款但本地订单已取消 → 标记待退款。
 */
@Component
public class PaymentReconcileJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconcileJob.class);

    @Autowired
    private PaymentRecordRepository paymentRecordRepository;
    @Autowired
    private OrderRepository orderRepository;

    /**
     * @param channelPaidOrderNos 渠道账单中已成功扣款的 orderNo 列表（示例由测试注入）
     */
    public int reconcileChannelSuccessButOrderCancelled(List<String> channelPaidOrderNos) {
        int fixed = 0;
        for (String orderNo : channelPaidOrderNos) {
            OrderEntity order = orderRepository.findById(orderNo).orElse(null);
            if (order == null || order.getStatus() != OrderService.OrderStatus.CANCELLED) {
                continue;
            }
            paymentRecordRepository.findAll().stream()
                    .filter(p -> orderNo.equals(p.getOrderNo()))
                    .forEach(p -> {
                        if (p.getStatus() == PaymentStatus.SUCCESS) {
                            p.setStatus(PaymentStatus.SYSTEM_AUTO_REFUNDED);
                            paymentRecordRepository.save(p);
                            log.warn("[Reconcile] 单边账自愈退款（模拟） orderNo={} paySerial={}",
                                    orderNo, p.getPaySerial());
                        }
                    });
            fixed++;
        }
        return fixed;
    }
}

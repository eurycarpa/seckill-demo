package com.blog.seckill.demo.order;

import com.blog.seckill.demo.model.DuplicateOrderException;
import com.blog.seckill.demo.model.OrderContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 订单落库与状态机 —— PostgreSQL 在秒杀链路中的职责边界。
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public enum OrderStatus {
        UNPAID, PAID, CANCELLED
    }

    @Autowired
    private OrderRepository orderRepository;

    @Transactional
    public void createOrder(OrderContext ctx) {
        try {
            OrderEntity entity = new OrderEntity();
            entity.setOrderNo(ctx.getOrderNo());
            entity.setUserId(ctx.getUserId());
            entity.setTicketId(ctx.getTicketId());
            entity.setPassengerId(ctx.getPassengerId());
            entity.setShardId(ctx.getShardId());
            entity.setSnapshotPrice(ctx.getSnapshotPrice());
            entity.setPriceVersion(ctx.getPriceVersion());
            entity.setRedisDegraded(ctx.isRedisDegraded());
            entity.setCouponId(ctx.getCouponId());
            entity.setStatus(OrderStatus.UNPAID);

            orderRepository.saveAndFlush(entity);

            log.debug("[示例代码] INSERT 订单 orderNo={} passengerId={} snapshotPrice={}分 priceVersion={} shardId={} status=UNPAID",
                    ctx.getOrderNo(), ctx.getPassengerId(), ctx.getSnapshotPrice(),
                    ctx.getPriceVersion(), ctx.getShardId());

        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            Throwable rootCause = e.getRootCause();
            String msg = (rootCause != null && rootCause.getMessage() != null) ? rootCause.getMessage() : "";
            if (msg.contains("uk_ticket_passenger") || msg.contains("passenger_id") || msg.contains("passenger")) {
                throw new DuplicateOrderException(DuplicateOrderException.Reason.PASSENGER);
            } else {
                throw new DuplicateOrderException(DuplicateOrderException.Reason.ORDER_NO);
            }
        }
    }

    public boolean hasOrder(String orderNo) {
        if (orderNo == null) {
            return false;
        }
        return orderRepository.existsById(orderNo);
    }

    public OrderStatus getStatus(String orderNo) {
        if (orderNo == null) {
            return null;
        }
        java.util.Optional<OrderEntity> opt = orderRepository.findById(orderNo);
        return opt.isPresent() ? opt.get().getStatus() : null;
    }

    /**
     * 支付成功：仅更新 DB 状态为 PAID（乐观锁 {@code status=UNPAID} 条件）。
     * <p>
     * <b>有意不删除 Redis {@code pending:{orderNo}}</b>——pending 是预扣凭证，成交权威态在 DB；
     * 保留至 TTL 便于幂等重入与对账追溯，不参与库存计数（详见 README「pending 生命周期」）。
     * 取消路径由 {@link #markCancelled} + {@code restore.lua} 负责删除 pending 并回补库存。
     */
    @Transactional
    public boolean markPaid(String orderNo, long callbackAmount, long snapshotPrice) {
        if (orderNo == null) {
            return false;
        }
        OrderEntity entity = orderRepository.findById(orderNo).orElse(null);
        if (entity == null) {
            log.warn("[示例代码] 支付回调订单不存在 orderNo={}", orderNo);
            return false;
        }
        if (callbackAmount != entity.getSnapshotPrice() || callbackAmount != snapshotPrice) {
            log.warn("[示例代码] 支付金额不符，拒绝 orderNo={} callback={} snapshot={}",
                    orderNo, callbackAmount, snapshotPrice);
            return false;
        }

        // 使用数据库乐观锁状态条件更新
        int updated = orderRepository.updateStatusToPaid(orderNo);
        if (updated == 0) {
            log.debug("[示例代码] 支付竞态失败 orderNo={} (可能订单已支付或已超时取消)", orderNo);
            return false;
        }

        log.debug("[示例代码] 支付成功 orderNo={} amount={}分", orderNo, callbackAmount);
        return true;
    }

    @Transactional
    public boolean markCancelled(String orderNo) {
        if (orderNo == null) {
            return false;
        }
        OrderEntity entity = orderRepository.findById(orderNo).orElse(null);
        if (entity == null) {
            log.info("[示例代码] 取消未生效(订单不存在) orderNo={}", orderNo);
            return false;
        }

        // 使用数据库乐观锁状态条件更新
        int updated = orderRepository.updateStatusToCancelled(orderNo);
        if (updated == 0) {
            log.debug("[示例代码] 取消未生效 orderNo={} (可能订单已支付或已超时取消)", orderNo);
            return false;
        }

        log.debug("[示例代码] 超时取消 orderNo={}", orderNo);
        return true;
    }
}

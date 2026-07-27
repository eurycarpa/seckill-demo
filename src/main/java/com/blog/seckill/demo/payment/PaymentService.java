package com.blog.seckill.demo.payment;

import com.blog.seckill.demo.order.OrderService;
import com.blog.seckill.demo.order.OrderSnapshotService;
import com.blog.seckill.demo.point.PointGrantService;
import com.blog.seckill.demo.redis.SeckillRedisClient;
import com.blog.seckill.demo.stock.ShardRouter;

import org.redisson.api.RLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 支付清算（阶段 4）：流水号 + 分布式锁 + DB 唯一约束防重复扣款。
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    @Autowired
    private OrderService orderService;
    @Autowired
    private PaymentRecordRepository paymentRecordRepository;
    @Autowired
    private PointGrantService pointGrantService;
    @Autowired
    private OrderSnapshotService orderSnapshotService;
    @Autowired
    private SeckillRedisClient redisClient;

    public boolean handleCallback(String orderNo, long amount, long snapshotPrice, String channel) {
        String paySerial = orderNo + ":" + channel;
        RLock lock = redisClient.getRedissonClient().getLock(ShardRouter.paySerialLockKey(paySerial));
        lock.lock();
        try {
            return handleCallbackUnderLock(orderNo, amount, snapshotPrice, channel, paySerial);
        } finally {
            lock.unlock();
        }
    }

    @Transactional
    protected boolean handleCallbackUnderLock(
            String orderNo, long amount, long snapshotPrice, String channel, String paySerial) {
        if (paymentRecordRepository.findById(paySerial).isPresent()) {
            log.info("[Payment] 流水幂等命中 paySerial={}", paySerial);
            return orderService.getStatus(orderNo) == OrderService.OrderStatus.PAID;
        }

        boolean paid = orderService.markPaid(orderNo, amount, snapshotPrice);
        if (!paid) {
            return false;
        }

        PaymentRecordEntity record = new PaymentRecordEntity();
        record.setPaySerial(paySerial);
        record.setOrderNo(orderNo);
        record.setChannel(channel);
        record.setAmountCent(amount);
        record.setStatus(PaymentStatus.SUCCESS);
        try {
            paymentRecordRepository.saveAndFlush(record);
        } catch (DataIntegrityViolationException e) {
            log.warn("[Payment] 并发插入流水冲突 paySerial={}", paySerial);
            return false;
        }

        orderSnapshotService.writePaid(orderNo);
        pointGrantService.grantAfterPayment(paySerial, orderNo, amount);
        log.debug("[Payment] 支付成功 paySerial={}", paySerial);
        return true;
    }
}

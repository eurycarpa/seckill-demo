package com.blog.seckill.demo.point;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.coupon.CouponTccService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 积分赠送（阶段 4）：支付流水号幂等。
 */
@Service
public class PointGrantService {

    private static final Logger log = LoggerFactory.getLogger(PointGrantService.class);

    @Autowired
    private PointLedgerRepository repository;
    @Autowired
    private SeckillProperties properties;
    @Autowired
    private CouponTccService couponTccService;

    @Transactional
    public void grantAfterPayment(String paySerial, String orderNo, long amountCent) {
        if (repository.findById(paySerial).isPresent()) {
            return;
        }
        long points = properties.getPoint().getPointsPerYuan() * (amountCent / 100);
        if (points <= 0) {
            points = properties.getPoint().getMinPoints();
        }
        PointLedgerEntity row = new PointLedgerEntity();
        row.setPaySerial(paySerial);
        row.setOrderNo(orderNo);
        row.setPoints(points);
        try {
            repository.saveAndFlush(row);
            couponTccService.confirm(orderNo);
            log.debug("[Point] 赠送积分 paySerial={} points={}", paySerial, points);
        } catch (DataIntegrityViolationException e) {
            log.debug("[Point] 幂等跳过 paySerial={}", paySerial);
        }
    }
}

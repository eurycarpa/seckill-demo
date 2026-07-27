package com.blog.seckill.demo.coupon;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 优惠券 TCC 分支（开发计划阶段 3）：空回滚 / 反向悬挂拦截。
 */
@Service
public class CouponTccService {

    private static final Logger log = LoggerFactory.getLogger(CouponTccService.class);
    private static final String COUPON_BRANCH = "coupon";

    @Autowired
    private TccTxControlRepository repository;

    @Transactional
    public boolean tryLock(String txId, long couponId) {
        var existing = repository.findByTxIdAndBranchId(txId, COUPON_BRANCH);
        if (existing.isPresent()) {
            if (existing.get().getStatus() == TccStatus.CANCELLED) {
                log.warn("[TCC] Cancel 先到，拒绝 Try（反向悬挂） txId={}", txId);
                return false;
            }
            return existing.get().getStatus() == TccStatus.TRY_SUCCESS;
        }
        TccTxControlEntity row = new TccTxControlEntity();
        row.setId(txId + ":" + COUPON_BRANCH);
        row.setTxId(txId);
        row.setBranchId(COUPON_BRANCH);
        row.setStatus(TccStatus.TRY_SUCCESS);
        row.setCouponId(couponId);
        repository.saveAndFlush(row);
        log.debug("[TCC] Try 成功 txId={} couponId={}", txId, couponId);
        return true;
    }

    @Transactional
    public void cancel(String txId) {
        var existing = repository.findByTxIdAndBranchId(txId, COUPON_BRANCH);
        if (existing.isEmpty()) {
            TccTxControlEntity row = new TccTxControlEntity();
            row.setId(txId + ":" + COUPON_BRANCH);
            row.setTxId(txId);
            row.setBranchId(COUPON_BRANCH);
            row.setStatus(TccStatus.CANCELLED);
            repository.saveAndFlush(row);
            log.debug("[TCC] 空回滚占位 txId={}", txId);
            return;
        }
        TccTxControlEntity row = existing.get();
        if (row.getStatus() == TccStatus.TRY_SUCCESS) {
            row.setStatus(TccStatus.CANCELLED);
            repository.save(row);
            log.debug("[TCC] Cancel 解锁优惠券 txId={}", txId);
        }
    }

    @Transactional
    public void confirm(String txId) {
        repository.findByTxIdAndBranchId(txId, COUPON_BRANCH).ifPresent(row -> {
            if (row.getStatus() == TccStatus.TRY_SUCCESS) {
                row.setStatus(TccStatus.CONFIRMED);
                repository.save(row);
                log.debug("[TCC] Confirm 核销 txId={}", txId);
            }
        });
    }
}

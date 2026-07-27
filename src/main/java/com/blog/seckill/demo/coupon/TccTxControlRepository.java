package com.blog.seckill.demo.coupon;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TccTxControlRepository extends JpaRepository<TccTxControlEntity, String> {

    Optional<TccTxControlEntity> findByTxIdAndBranchId(String txId, String branchId);
}

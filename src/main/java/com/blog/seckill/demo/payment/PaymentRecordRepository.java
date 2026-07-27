package com.blog.seckill.demo.payment;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRecordRepository extends JpaRepository<PaymentRecordEntity, String> {

    Optional<PaymentRecordEntity> findByOrderNoAndChannel(String orderNo, String channel);
}

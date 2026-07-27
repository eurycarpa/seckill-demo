package com.blog.seckill.demo.point;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PointLedgerRepository extends JpaRepository<PointLedgerEntity, String> {
}

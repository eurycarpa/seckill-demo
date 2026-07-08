package com.blog.seckill.demo.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository extends JpaRepository<OrderEntity, String> {

    @Modifying(clearAutomatically = true)
    @Query("UPDATE OrderEntity o SET o.status = 'PAID' WHERE o.orderNo = :orderNo AND o.status = 'UNPAID'")
    int updateStatusToPaid(String orderNo);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE OrderEntity o SET o.status = 'CANCELLED' WHERE o.orderNo = :orderNo AND o.status = 'UNPAID'")
    int updateStatusToCancelled(String orderNo);
}

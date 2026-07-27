package com.blog.seckill.demo.order;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "seckill_order", uniqueConstraints = {
    @UniqueConstraint(name = "uk_ticket_passenger", columnNames = {"ticketId", "passengerId"})
})
public class OrderEntity {

    @Id
    private String orderNo;

    private Long userId;
    private Long ticketId;
    private Long passengerId;
    private int shardId;
    private long snapshotPrice;
    private long priceVersion;
    private boolean redisDegraded;

    private Long couponId;

    @Enumerated(EnumType.STRING)
    private OrderService.OrderStatus status;

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getTicketId() {
        return ticketId;
    }

    public void setTicketId(Long ticketId) {
        this.ticketId = ticketId;
    }

    public Long getPassengerId() {
        return passengerId;
    }

    public void setPassengerId(Long passengerId) {
        this.passengerId = passengerId;
    }

    public int getShardId() {
        return shardId;
    }

    public void setShardId(int shardId) {
        this.shardId = shardId;
    }

    public long getSnapshotPrice() {
        return snapshotPrice;
    }

    public void setSnapshotPrice(long snapshotPrice) {
        this.snapshotPrice = snapshotPrice;
    }

    public long getPriceVersion() {
        return priceVersion;
    }

    public void setPriceVersion(long priceVersion) {
        this.priceVersion = priceVersion;
    }

    public boolean isRedisDegraded() {
        return redisDegraded;
    }

    public void setRedisDegraded(boolean redisDegraded) {
        this.redisDegraded = redisDegraded;
    }

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }

    public OrderService.OrderStatus getStatus() {
        return status;
    }

    public void setStatus(OrderService.OrderStatus status) {
        this.status = status;
    }
}

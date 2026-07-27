package com.blog.seckill.demo.coupon;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "tcc_tx_control", uniqueConstraints = {
        @UniqueConstraint(name = "uk_tx_branch", columnNames = {"txId", "branchId"})
})
public class TccTxControlEntity {

    @Id
    private String id;

    private String txId;
    private String branchId;

    @Enumerated(EnumType.STRING)
    private TccStatus status;

    private Long couponId;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTxId() {
        return txId;
    }

    public void setTxId(String txId) {
        this.txId = txId;
    }

    public String getBranchId() {
        return branchId;
    }

    public void setBranchId(String branchId) {
        this.branchId = branchId;
    }

    public TccStatus getStatus() {
        return status;
    }

    public void setStatus(TccStatus status) {
        this.status = status;
    }

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }
}

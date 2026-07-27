package com.blog.seckill.demo.point;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "point_ledger", uniqueConstraints = {
        @UniqueConstraint(name = "uk_point_pay_serial", columnNames = {"paySerial"})
})
public class PointLedgerEntity {

    @Id
    private String paySerial;

    private String orderNo;
    private long points;

    public String getPaySerial() {
        return paySerial;
    }

    public void setPaySerial(String paySerial) {
        this.paySerial = paySerial;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public long getPoints() {
        return points;
    }

    public void setPoints(long points) {
        this.points = points;
    }
}

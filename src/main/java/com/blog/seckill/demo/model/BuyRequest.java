package com.blog.seckill.demo.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 抢票 HTTP 请求体。
 * <p>
 * 对应前端点击「立即抢购」时 POST /api/buy 提交的 JSON。
 * <p>
 * <b>字段设计说明</b>：
 * <ul>
 *   <li>{@code orderNo} 必须由<strong>客户端生成</strong>并在重试时保持不变，作为全链路幂等键</li>
 *   <li>{@code userId} 是登录账号，可与 passengerId 不同（帮他人代购）</li>
 *   <li>{@code passengerId} 是实际观演人，配合 DB 唯一索引防同场次重复购票</li>
 *   <li>{@code token} 是动态 HMAC 签名，不是短链接</li>
 * </ul>
 */
public class BuyRequest {

    /**
     * 客户端幂等订单号，格式建议：ORD-{timestamp}-{random}。
     * <p>
     * 全链路幂等依赖此字段：
     * MQ 重试、Redis SETNX、DB uk_order_no 都绑定 orderNo。
     * 禁止由服务端雪花算法生成（客户端重试时会变成新订单）。
     */
    @NotBlank
    private String orderNo;

    /** 当前登录用户 ID，用于分片路由 hash(uid) 和 Token 验签 */
    @NotNull
    private Long userId;

    /** 场次/票品 ID，如某场演唱会 */
    @NotNull
    private Long ticketId;

    /**
     * 观演人 ID（实名购票场景）。
     * 与 userId 分离的原因：允许帮家人买多张（§五.2 方案2）。
     * DB 唯一索引：uk_ticket_passenger(ticket_id, passenger_id)。
     */
    @NotNull
    private Long passengerId;

    /**
     * 动态 Token，由客户端或网关用 HMAC 本地计算。
     * 因子：uid + ticketId + priceVersion + 分钟级时间戳。
     * 详见 token/SeckillTokenService.java。
     */
    @NotBlank
    private String token;

    /** 可选优惠券 ID，触发 Redis 票+券双重预扣 */
    private Long couponId;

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

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }
}

package com.blog.seckill.demo.model;

/**
 * 预扣成功后贯穿 MQ → 消费者 → 订单表的上下文对象。
 * <p>
 * 相当于「预扣瞬间的业务快照」，消息体、pending Redis Hash、订单行都应有相同字段。
 * <p>
 * <b>为什么需要这个对象？</b>
 * 异步链路跨越 MQ、MySQL、Redis 回补多个系统，
 * 必须在预扣成功那一刻把所有关键信息冻结下来，后续不再回查商品表。
 */
public class OrderContext {

    /** 幂等订单号，全链路主键 */
    private String orderNo;

    /** 下单用户（登录账号） */
    private Long userId;

    /** 场次 ID */
    private Long ticketId;

    /** 观演人 ID，DB 唯一索引维度 */
    private Long passengerId;

    /**
     * 预扣发生的分片 ID。
     * <p>
     * <b>极其重要</b>：可能是 Fallback 后的分片，不一定是 hash(uid) 的首选分片。
     * 超时取消回补库存时必须还到此分片，否则会「还错分片」（§四.3 典型坑）。
     */
    private int shardId;

    /**
     * 成交价格快照（单位：分）。
     * 支付回调校验：callbackAmount == snapshotPrice，禁止读商品表实时价（§四.4）。
     */
    private long snapshotPrice;

    /**
     * 预扣时的价格版本号。
     * 对账任务校验：order.price_version 与预扣时 Redis 记录一致。
     */
    private long priceVersion;

    /** 是否是 Redis 降级订单 */
    private boolean redisDegraded;

    /** 分布式事务分支 ID，示例中与 orderNo 相同 */
    private String txId;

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

    public String getTxId() {
        return txId;
    }

    public void setTxId(String txId) {
        this.txId = txId;
    }

    public Long getCouponId() {
        return couponId;
    }

    public void setCouponId(Long couponId) {
        this.couponId = couponId;
    }
}
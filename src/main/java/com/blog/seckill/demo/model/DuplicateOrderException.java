package com.blog.seckill.demo.model;

/**
 * 创单时 DB 唯一约束冲突，区分 orderNo 重复与观演人重复。
 * <p>
 * PASSENGER 冲突时必须回补 Redis 预扣库存，否则会造成库存泄漏。
 */
public class DuplicateOrderException extends RuntimeException {

    public enum Reason {
        /** uk_order_no 冲突，MQ 重试幂等 */
        ORDER_NO,
        /** uk_ticket_passenger 冲突，需回补 Redis 预扣库存 */
        PASSENGER
    }

    private final Reason reason;

    public DuplicateOrderException(Reason reason) {
        super("duplicate order: " + reason);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}

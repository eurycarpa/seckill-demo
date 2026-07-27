package com.blog.seckill.demo.model;

import java.util.List;

/**
 * Redis Lua 单次预扣的返回结果。
 * <p>
 * 封装扣减是否成功、落在哪个分片、以及价格快照信息，
 * 供 SeckillController 组装 OrderContext 和 MQ 消息。
 */
public class DeductResult {

    /**
     * Lua 返回的状态码语义。
     * <ul>
     * <li>SUCCESS — 首选分片扣减成功</li>
     * <li>SHARD_EMPTY_FALLBACK_OK — Fallback 后在其他分片扣减成功</li>
     * <li>SHARD_EMPTY_NO_STOCK — 本分片空，remain &gt; 0，应继续 Fallback</li>
     * <li>SOLD_OUT — 全局 remain == 0，真售罄</li>
     * <li>FALLBACK_EXHAUSTED — Fallback 次数用尽但 remain 仍 &gt; 0，不能标全场售罄</li>
     * </ul>
     */
    public enum Code {
        SUCCESS,
        SOLD_OUT,
        SHARD_EMPTY_FALLBACK_OK,
        SHARD_EMPTY_NO_STOCK,
        FALLBACK_EXHAUSTED,
        ORDER_CANCELLED,
        PRICE_VERSION_MISMATCH,
        PASSENGER_DUPLICATE,
        COUPON_UNAVAILABLE
    }

    private final Code code;

    /** 实际扣减的分片（Fallback 后可能与首选分片不同） */
    private final int shardId;

    /** 预扣瞬间读取的价格快照（分） */
    private final long snapshotPrice;

    /** 预扣瞬间的价格版本号 */
    private final long priceVersion;

    /** Fallback 过程中确认为空的分片，供本地售罄缓存精确标记 */
    private final List<Integer> emptyShards;

    private DeductResult(Code code, int shardId, long snapshotPrice, long priceVersion,
            List<Integer> emptyShards) {
        this.code = code;
        this.shardId = shardId;
        this.snapshotPrice = snapshotPrice;
        this.priceVersion = priceVersion;
        this.emptyShards = emptyShards == null ? List.of() : List.copyOf(emptyShards);
    }

    /** 首选分片扣减成功 */
    public static DeductResult success(int shardId, long snapshotPrice, long priceVersion) {
        return new DeductResult(Code.SUCCESS, shardId, snapshotPrice, priceVersion, List.of());
    }

    /** Fallback 分片扣减成功 */
    public static DeductResult fallbackSuccess(int shardId, long snapshotPrice, long priceVersion) {
        return new DeductResult(Code.SHARD_EMPTY_FALLBACK_OK, shardId, snapshotPrice, priceVersion, List.of());
    }

    /** 全场售罄（remain <= 0） */
    public static DeductResult soldOut() {
        return new DeductResult(Code.SOLD_OUT, -1, 0, 0, List.of());
    }

    /** 本分片空但全场可能有货（remain > 0），应 Fallback */
    public static DeductResult shardEmpty(int shardId) {
        return new DeductResult(Code.SHARD_EMPTY_NO_STOCK, shardId, 0, 0, List.of(shardId));
    }

    /** Fallback 次数用尽，remain 仍 > 0，不能当作全场售罄 */
    public static DeductResult fallbackExhausted(List<Integer> emptyShards) {
        int lastShard = emptyShards.isEmpty() ? -1 : emptyShards.get(emptyShards.size() - 1);
        return new DeductResult(Code.FALLBACK_EXHAUSTED, lastShard, 0, 0, emptyShards);
    }

    /** 订单已被超时取消，拒绝扣减 */
    public static DeductResult orderCancelled() {
        return new DeductResult(Code.ORDER_CANCELLED, -1, 0, 0, List.of());
    }

    /** 价格版本不匹配，拒绝扣减 */
    public static DeductResult priceVersionMismatch() {
        return new DeductResult(Code.PRICE_VERSION_MISMATCH, -1, 0, 0, List.of());
    }

    /** 观演人重复购票（Lua 前置拦截） */
    public static DeductResult passengerDuplicate() {
        return new DeductResult(Code.PASSENGER_DUPLICATE, -1, 0, 0, List.of());
    }

    /** 优惠券不可用或已被锁定（Lua 双重预扣） */
    public static DeductResult couponUnavailable() {
        return new DeductResult(Code.COUPON_UNAVAILABLE, -1, 0, 0, List.of());
    }

    /**
     * 解析 Lua 返回值：code 1=成功, 0=全场售罄, -1=本分片空, -2=已取消, -3=版本不匹配, -4=观演人重复, -5=优惠券不可用
     */
    public static DeductResult fromLua(long code, int shardId, long snapshotPrice, long priceVersion) {
        if (code == 1) {
            return success(shardId, snapshotPrice, priceVersion);
        }
        if (code == 0) {
            return soldOut();
        }
        if (code == -1) {
            return shardEmpty(shardId);
        }
        if (code == -2) {
            return orderCancelled();
        }
        if (code == -3) {
            return priceVersionMismatch();
        }
        if (code == -4) {
            return passengerDuplicate();
        }
        if (code == -5) {
            return couponUnavailable();
        }
        return soldOut();
    }

    /** 是否应继续 Fallback（本分片空，非全场售罄） */
    public boolean shouldFallback() {
        return code == Code.SHARD_EMPTY_NO_STOCK;
    }

    /** 是否扣减成功（含 Fallback 成功） */
    public boolean isSuccess() {
        return code == Code.SUCCESS || code == Code.SHARD_EMPTY_FALLBACK_OK;
    }

    /** 是否应标记全场售罄本地缓存（仅 Lua 确认 remain==0） */
    public boolean isGlobalSoldOut() {
        return code == Code.SOLD_OUT;
    }

    public Code getCode() {
        return code;
    }

    public int getShardId() {
        return shardId;
    }

    public long getSnapshotPrice() {
        return snapshotPrice;
    }

    public long getPriceVersion() {
        return priceVersion;
    }

    public List<Integer> getEmptyShards() {
        return emptyShards;
    }
}

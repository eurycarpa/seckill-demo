package com.blog.seckill.demo.model;

/**
 * 抢票接口的<strong>同步</strong>返回值。
 * <p>
 * 对应文章 §五.1「伪同步设计」：接口不等待 MySQL 落库，立刻返回状态。
 * <p>
 * <b>前端收到 QUEUING 后的动作</b>：
 * <ol>
 *   <li>按钮置灰，禁止重复点击</li>
 *   <li>显示 Loading「排队中」</li>
 *   <li>用 requestId 建立 SSE 长连接等待出票结果</li>
 *   <li>SSE 超时则降频轮询 GET /api/order/status?requestId=xxx</li>
 * </ol>
 */
public class BuyResult {

    /**
     * 同步返回的三种状态。
     * <p>
     * 注意：QUEUING 不代表「已买到票」，只代表 Redis 预扣成功、MQ 已投递。
     * 最终是否创单成功由异步消费者决定。
     */
    public enum Status {
        /** Redis 预扣成功，MQ 已投递，等待异步落库 */
        QUEUING,
        /** 库存不足（全场或 Fallback 后仍无票） */
        SOLD_OUT,
        /** Token 无效、Sentinel 限流、参数错误等 */
        REJECTED,
        /** Fallback 探测耗尽但 remain>0，应提示用户重试而非售罄 */
        RETRY
    }

    private Status status;

    /**
     * 供前端订阅 SSE / 轮询的唯一标识。
     * 示例代码中直接用 orderNo；生产可用独立 requestId。
     */
    private String requestId;

    /** 给用户看的提示文案 */
    private String message;

    public static BuyResult queuing(String requestId) {
        BuyResult r = new BuyResult();
        r.status = Status.QUEUING;
        r.requestId = requestId;
        r.message = "排队中";
        return r;
    }

    public static BuyResult soldOut() {
        BuyResult r = new BuyResult();
        r.status = Status.SOLD_OUT;
        r.message = "已售罄";
        return r;
    }

    public static BuyResult rejected(String message) {
        BuyResult r = new BuyResult();
        r.status = Status.REJECTED;
        r.message = message;
        return r;
    }

    public static BuyResult retry(String message) {
        BuyResult r = new BuyResult();
        r.status = Status.RETRY;
        r.message = message;
        return r;
    }

    public Status getStatus() {
        return status;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getMessage() {
        return message;
    }
}

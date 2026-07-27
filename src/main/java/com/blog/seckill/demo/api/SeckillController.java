package com.blog.seckill.demo.api;

import com.blog.seckill.demo.cache.SoldOutLocalCache;
import com.blog.seckill.demo.model.BuyRequest;
import com.blog.seckill.demo.model.BuyResult;
import com.blog.seckill.demo.model.DeductResult;
import com.blog.seckill.demo.model.OrderContext;
import com.blog.seckill.demo.mq.CreateOrderMessagingFacade;
import com.blog.seckill.demo.order.OrderSnapshotService;
import com.blog.seckill.demo.price.PriceSnapshotService;
import com.blog.seckill.demo.security.GatewayAttestationService;
import com.blog.seckill.demo.stock.RedisStockService;
import com.blog.seckill.demo.stock.ShardRouter;
import com.blog.seckill.demo.token.SeckillTokenService;

import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 抢票 API 入口 —— 多层漏斗：Token → Caffeine → Redis Lua → Outbox → 伪同步返回。
 */
@RestController
@RequestMapping("/api")
public class SeckillController {

    private static final Logger log = LoggerFactory.getLogger(SeckillController.class);

    @Autowired
    private SeckillTokenService tokenService;
    @Autowired
    private GatewayAttestationService gatewayAttestationService;
    @Autowired
    private SoldOutLocalCache soldOutLocalCache;
    @Autowired
    private RedisStockService redisStockService;
    @Autowired
    private CreateOrderMessagingFacade createOrderMessaging;
    @Autowired
    private OrderSnapshotService orderSnapshotService;
    @Autowired
    private PriceSnapshotService priceSnapshotService;
    @Autowired
    private ShardRouter shardRouter;

    @PostMapping("/buy")
    public BuyResult buy(
            @Valid @RequestBody BuyRequest req,
            @RequestHeader(value = GatewayAttestationService.HEADER_ATTESTATION, required = false)
            String gatewayAttestation) {
        long ticketId = req.getTicketId();
        long userId = req.getUserId();
        long passengerId = req.getPassengerId();
        String orderNo = req.getOrderNo();

        long priceVersion = priceSnapshotService.currentVersion(ticketId);
        boolean gatewayVerified = gatewayAttestationService.verify(
                gatewayAttestation, userId, ticketId, priceVersion);
        if (!gatewayVerified && !tokenService.verify(req.getToken(), userId, ticketId, priceVersion)) {
            return BuyResult.rejected("Token 无效或已过期（可能已改价）");
        }

        int preferredShard = shardRouter.preferredShard(userId);

        if (soldOutLocalCache.isGlobalSoldOut(ticketId)) {
            return BuyResult.soldOut();
        }

        if (soldOutLocalCache.isSoldOut(ticketId, preferredShard)) {
            // 分片本地售罄 ≠ 全场售罄，继续走 Redis Fallback
        }

        createOrderMessaging.beginStockTransaction(orderNo);

        DeductResult deduct;
        try {
            deduct = redisStockService.deduct(
                    ticketId, userId, passengerId, orderNo, priceVersion, req.getCouponId());
        } catch (Exception e) {
            createOrderMessaging.rollbackStockTransaction(orderNo);
            log.error("Redis 预扣异常，快速失败（不穿透 DB 降级）", e);
            return BuyResult.rejected("系统繁忙，请稍后再试");
        }

        if (!deduct.isSuccess()) {
            createOrderMessaging.rollbackStockTransaction(orderNo);
            if (deduct.getCode() == DeductResult.Code.ORDER_CANCELLED) {
                return BuyResult.rejected("订单已超时取消，拒绝预扣");
            }
            if (deduct.getCode() == DeductResult.Code.PRICE_VERSION_MISMATCH) {
                return BuyResult.rejected("商品价格已发生变动，请重新下单");
            }
            if (deduct.getCode() == DeductResult.Code.PASSENGER_DUPLICATE) {
                return BuyResult.rejected("该观演人本场次已购票");
            }
            if (deduct.getCode() == DeductResult.Code.COUPON_UNAVAILABLE) {
                return BuyResult.rejected("优惠券不可用或已被占用");
            }
            if (deduct.getCode() == DeductResult.Code.FALLBACK_EXHAUSTED) {
                for (int emptyShard : deduct.getEmptyShards()) {
                    soldOutLocalCache.markShardSoldOut(ticketId, emptyShard);
                }
                return BuyResult.retry("当前排队人数过多，请立即重试");
            }
            if (deduct.isGlobalSoldOut()) {
                soldOutLocalCache.markGlobalSoldOut(ticketId);
            } else {
                for (int emptyShard : deduct.getEmptyShards()) {
                    soldOutLocalCache.markShardSoldOut(ticketId, emptyShard);
                }
            }
            return BuyResult.soldOut();
        }

        OrderContext ctx = new OrderContext();
        ctx.setOrderNo(orderNo);
        ctx.setUserId(userId);
        ctx.setTicketId(ticketId);
        ctx.setPassengerId(passengerId);
        ctx.setShardId(deduct.getShardId());
        ctx.setSnapshotPrice(deduct.getSnapshotPrice());
        ctx.setPriceVersion(deduct.getPriceVersion());
        ctx.setTxId(orderNo);
        ctx.setCouponId(req.getCouponId());

        createOrderMessaging.afterDeductSuccess(ctx);
        orderSnapshotService.writeQueued(orderNo);
        return BuyResult.queuing(orderNo);
    }
}

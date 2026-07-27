package com.blog.seckill.demo.mq;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.model.OrderContext;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 创单消息统一入口：可选半消息 + Outbox（库存路径 vs 支付 Outbox 分离）。
 */
@Component
public class CreateOrderMessagingFacade {

    @Autowired
    private OrderMessageProducer orderMessageProducer;
    @Autowired
    private StockHalfMessageCoordinator halfMessageCoordinator;
    @Autowired
    private SeckillProperties properties;

    public void beginStockTransaction(String orderNo) {
        if (properties.getMq().isUseHalfMessage()) {
            halfMessageCoordinator.prepare(orderNo);
        }
    }

    public void rollbackStockTransaction(String orderNo) {
        if (properties.getMq().isUseHalfMessage()) {
            halfMessageCoordinator.rollback(orderNo);
        }
    }

    public boolean afterDeductSuccess(OrderContext ctx) {
        if (properties.getMq().isUseHalfMessage()) {
            halfMessageCoordinator.commit(ctx.getOrderNo());
        }
        return orderMessageProducer.sendCreateOrderMessage(ctx);
    }
}

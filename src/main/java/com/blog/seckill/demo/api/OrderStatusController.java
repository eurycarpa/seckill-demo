package com.blog.seckill.demo.api;

import java.util.Map;

import com.blog.seckill.demo.order.OrderSnapshotService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 订单状态短轮询（阶段 3）：仅读 Redis 快照，未命中视为排队中。
 */
@RestController
@RequestMapping("/api/order")
public class OrderStatusController {

    @Autowired
    private OrderSnapshotService snapshotService;

    @GetMapping("/status/{orderNo}")
    public Map<String, String> status(@PathVariable String orderNo) {
        return snapshotService.readSnapshot(orderNo);
    }
}

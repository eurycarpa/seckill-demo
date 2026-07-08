package com.blog.seckill.demo.api;

import java.util.Map;

import com.blog.seckill.demo.price.PriceSnapshotService;
import com.blog.seckill.demo.security.GatewayAttestationService;
import com.blog.seckill.demo.token.SeckillTokenService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo 用 Token 生成接口 —— 便于本地调用 {@code POST /api/buy} 时获取合法 HMAC Token。
 * <p>
 * 生产环境 Token 由客户端或 Gateway 本地计算，不应暴露此接口。
 */
@RestController
@RequestMapping("/api")
public class TokenController {

    @Autowired
    private SeckillTokenService tokenService;
    @Autowired
    private PriceSnapshotService priceSnapshotService;
    @Autowired
    private GatewayAttestationService gatewayAttestationService;

    @GetMapping("/token")
    public Map<String, Object> generateToken(
            @RequestParam long userId,
            @RequestParam long ticketId) {
        long priceVersion = priceSnapshotService.currentVersion(ticketId);
        String token = tokenService.generateToken(userId, ticketId, priceVersion);
        String gatewayAttestation = gatewayAttestationService.generate(userId, ticketId, priceVersion);
        return Map.of(
                "token", token,
                "gatewayAttestation", gatewayAttestation,
                "userId", userId,
                "ticketId", ticketId,
                "priceVersion", priceVersion);
    }
}

package com.blog.seckill.demo.gateway;

import com.blog.seckill.demo.security.GatewayAttestationService;
import com.blog.seckill.demo.token.SeckillTokenService;

/**
 * Spring Cloud Gateway 全局过滤器 —— 动态 Token 验签 + 内网 HMAC 凭证下传。
 */
public class SeckillTokenGlobalFilter {

    private final SeckillTokenService tokenService;
    private final GatewayAttestationService attestationService;

    public static final String HEADER_TOKEN = "X-Seckill-Token";
    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_TICKET_ID = "X-Ticket-Id";

    /** @deprecated 可被客户端伪造，请改用 {@link GatewayAttestationService#HEADER_ATTESTATION} */
    @Deprecated
    public static final String HEADER_GATEWAY_VERIFIED = "X-Gateway-Token-Verified";

    public SeckillTokenGlobalFilter(
            SeckillTokenService tokenService,
            GatewayAttestationService attestationService) {
        this.tokenService = tokenService;
        this.attestationService = attestationService;
    }

    /**
     * @return 验签通过时 Pod 应收到的 {@link GatewayAttestationService#HEADER_ATTESTATION} 值
     */
    public String attestationForVerifiedRequest(long userId, long ticketId, long priceVersion) {
        return attestationService.generate(userId, ticketId, priceVersion);
    }

    public boolean shouldAllow(String path, String token, long userId, long ticketId, long priceVersion) {

        if (path.startsWith("/actuator")
                || path.equals("/api/time")
                || path.startsWith("/api/ticket/detail")) {
            return true;
        }

        if (path.equals("/api/buy")) {
            if (token == null || token.isBlank()) {
                return false;
            }
            return tokenService.verify(token, userId, ticketId, priceVersion);
        }

        if (path.startsWith("/api/order/stream")) {
            return true;
        }

        return true;
    }

    public static String forbiddenBody() {
        return "{\"code\":403,\"msg\":\"token invalid or expired\"}";
    }
}

package com.blog.seckill.demo.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.blog.seckill.demo.config.SeckillProperties;

import org.springframework.stereotype.Service;

/**
 * Gateway → Pod 内网凭证：HMAC 签名，替代可被客户端伪造的 {@code X-Gateway-Token-Verified=true}。
 * <p>
 * Gateway 在 Token 验签通过后计算 {@code HMAC(userId:ticketId:priceVersion)} 写入 Header；
 * Pod 用相同 {@code gateway-internal-secret} 校验，通过则跳过重复 Token 验签。
 */
@Service
public class GatewayAttestationService {

    public static final String HEADER_ATTESTATION = "X-Gateway-Attestation";

    private final byte[] secret;

    public GatewayAttestationService(SeckillProperties properties) {
        this.secret = properties.getSecurity().getGatewayInternalSecret()
                .getBytes(StandardCharsets.UTF_8);
    }

    public String generate(long userId, long ticketId, long priceVersion) {
        String payload = payload(userId, ticketId, priceVersion);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                hmac(payload).getBytes(StandardCharsets.UTF_8));
    }

    public boolean verify(String attestation, long userId, long ticketId, long priceVersion) {
        if (attestation == null || attestation.isBlank()) {
            return false;
        }
        try {
            String expected = generate(userId, ticketId, priceVersion);
            return java.security.MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    attestation.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    private static String payload(long userId, long ticketId, long priceVersion) {
        return userId + ":" + ticketId + ":" + priceVersion;
    }

    private String hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : raw) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Gateway attestation HMAC 失败", e);
        }
    }
}

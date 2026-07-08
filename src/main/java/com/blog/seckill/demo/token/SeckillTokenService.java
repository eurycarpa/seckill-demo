package com.blog.seckill.demo.token;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 动态 Token 生成与校验 —— 无状态 HMAC 方案。
 * <p>
 * <b>对应博文章节</b>：§二「CDN 动静分离与动态 URL 隐藏」中的方案2「去中心化无状态 Token」。
 * <p>
 * <b>要解决什么问题？</b>
 * <ul>
 *   <li>黄牛若提前知道静态 {@code POST /api/buy}，可绕过前端直接脚本轰炸</li>
 *   <li>图形验证码可被 OCR/打码平台秒破，挡不住机器流量</li>
 *   <li>集中式 {@code /api/get_token} 在秒杀前 1~3 秒会被百万用户冲垮（方案1 的局限）</li>
 * </ul>
 * <p>
 * <b>本方案核心思想</b>：Token 由客户端或网关用共享密钥<strong>本地计算</strong>，
 * 网关验签通过才放行，零后端 I/O。
 * <p>
 * <b>⚠️ 常见误解：这不是短链接</b>
 * <ul>
 *   <li>短链（t.cn/xxx）用于短信/微信引流，点击后 302 到落地页</li>
 *   <li>本 Token 保护的是抢票 API，与短链服务无关</li>
 * </ul>
 */
@Service
public class SeckillTokenService {

    /**
     * 分钟级时间戳格式，东八区。
     * Token 绑定「当前分钟」，过期后自动失效，防止 Token 被截获后长期使用。
     * 生产可放宽为 ±1 分钟容忍客户端时钟偏差。
     */
    private static final DateTimeFormatter MINUTE_FMT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneOffset.ofHours(8));

    @Autowired
    private com.blog.seckill.demo.config.SeckillProperties properties;

    /**
     * HMAC 共享密钥的字节数组。
     * 网关集群与业务集群必须持有相同 secret，通过配置中心下发，禁止硬编码在源码。
     */
    private byte[] secret;

    @jakarta.annotation.PostConstruct
    public void init() {
        this.secret = properties.getToken().getSecret().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 生成动态 Token（客户端或网关调用）。
     * <p>
     * <b>拼接规则</b>：{@code payload = uid:ticketId:priceVersion:minute}
     * <br>
     * <b>签名</b>：{@code signature = HMAC-SHA256(payload, secret)}
     * <br>
     * <b>最终 Token</b>：Base64UrlEncode({@code payload:signature})
     * <p>
     * <b>为什么因子里要包含 priceVersion？</b>（§四.4）
     * 运营改价后 price_version 递增，旧 Token 因 version 不匹配而验签失败，
     * 网关直接 403，无需等业务层拦截。
     * <p>
     * <b>为什么用分钟级时间戳而非秒级？</b>
     * 秒级过严，客户端时钟偏差 + 网络延迟易导致合法用户被拒；
     * 分钟级在防重放与用户体验之间折中。
     *
     * @param userId       当前登录用户 ID
     * @param ticketId     场次/商品 ID
     * @param priceVersion 当前价格版本号，从 Redis 或 DB 读取
     * @return URL 安全的 Base64 编码 Token 字符串
     */
    public String generateToken(long userId, long ticketId, long priceVersion) {
        // 取当前分钟，如 202607062215
        String minute = MINUTE_FMT.format(Instant.now());

        // 明文载荷，冒号分隔，验签时按同样规则解析
        String payload = userId + ":" + ticketId + ":" + priceVersion + ":" + minute;

        // 对载荷做 HMAC，得到十六进制签名字符串
        String signature = hmacSha256(payload);

        // payload:signature 整体 Base64 编码，避免特殊字符污染 URL
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (payload + ":" + signature).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 校验 Token 是否合法（网关层调用，失败返回 403）。
     * <p>
     * <b>校验步骤</b>：
     * <ol>
     *   <li>Base64 解码</li>
     *   <li>按冒号拆成 5 段：uid / ticketId / priceVersion / minute / signature</li>
     *   <li>比对 uid、ticketId、priceVersion 与请求参数一致</li>
     *   <li>校验 minute 在有效时间窗内</li>
     *   <li>重新计算 HMAC，与 signature 比对（防篡改）</li>
     * </ol>
     * <p>
     * <b>放在哪一层？</b>
     * 强烈建议在 Nginx OpenResty 或 API Gateway 执行，非法请求不进业务 Pod。
     *
     * @param token        请求携带的 Token
     * @param userId       请求声明的用户 ID（应与 Token 内一致，防伪造他人身份）
     * @param ticketId     请求的场次 ID
     * @param priceVersion 当前最新价格版本（改价后旧 Token 的 version 对不上，验签失败）
     * @return true=合法，false=拒绝
     */
    public boolean verify(String token, long userId, long ticketId, long priceVersion) {
        try {
            // ① Base64 解码得到明文：uid:ticketId:version:minute:signature
            String decoded = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = decoded.split(":");
            if (parts.length != 5) {
                return false; // 格式不对，可能是伪造
            }

            long tokenUserId = Long.parseLong(parts[0]);
            long tokenTicketId = Long.parseLong(parts[1]);
            long tokenPriceVersion = Long.parseLong(parts[2]);
            String minute = parts[3];
            String signature = parts[4];

            // ② 身份与版本绑定校验：防止用他人 Token 或改价前的旧 Token
            if (tokenUserId != userId || tokenTicketId != ticketId || tokenPriceVersion != priceVersion) {
                return false;
            }

            // ③ 时间窗校验：Token 只在有效分钟内可用
            if (!isMinuteValid(minute)) {
                return false;
            }

            // ④ 重算 HMAC，与 Token 内签名比对（常量时间比较，防止时序攻击）
            String expectedPayload = tokenUserId + ":" + tokenTicketId + ":" + tokenPriceVersion + ":" + minute;
            String expectedSig = hmacSha256(expectedPayload);
            return java.security.MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    signature.getBytes(StandardCharsets.UTF_8));

        } catch (Exception e) {
            // 解码失败、数字解析失败等，一律视为非法 Token
            return false;
        }
    }

    /**
     * 判断 Token 中的分钟戳是否仍在有效窗口。
     * <p>
     * 示例代码简化：只接受「当前分钟」。
     * 生产建议：接受 currentMinute-1 / current / currentMinute+1，容忍时钟偏差。
     */
    private boolean isMinuteValid(String tokenMinute) {
        Instant now = Instant.now();
        String current = MINUTE_FMT.format(now);
        if (current.equals(tokenMinute)) {
            return true;
        }
        String prev = MINUTE_FMT.format(now.minusSeconds(60));
        if (prev.equals(tokenMinute)) {
            return true;
        }
        String next = MINUTE_FMT.format(now.plusSeconds(60));
        return next.equals(tokenMinute);
    }

    /**
     * HMAC-SHA256 签名，输出小写十六进制字符串。
     *
     * @param data 待签名的明文载荷
     */
    private String hmacSha256(String data) {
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
            throw new IllegalStateException("HMAC 计算失败，检查 JDK 是否支持 HmacSHA256", e);
        }
    }
}

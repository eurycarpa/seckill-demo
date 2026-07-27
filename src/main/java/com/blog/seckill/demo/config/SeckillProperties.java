package com.blog.seckill.demo.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 秒杀示例代码统一配置，对应 {@code application.yml} 中 {@code seckill.*} 节点。
 */
@ConfigurationProperties(prefix = "seckill")
public class SeckillProperties {

    private final Token token = new Token();
    private final Stock stock = new Stock();
    private final Redis redis = new Redis();
    private final Demo demo = new Demo();
    private final Mq mq = new Mq();
    private final Reconcile reconcile = new Reconcile();
    private final Security security = new Security();
    private final Outbox outbox = new Outbox();
    private final Order order = new Order();
    private final Point point = new Point();

    public Token getToken() {
        return token;
    }

    public Stock getStock() {
        return stock;
    }

    public Redis getRedis() {
        return redis;
    }

    public Demo getDemo() {
        return demo;
    }

    public Mq getMq() {
        return mq;
    }

    public Reconcile getReconcile() {
        return reconcile;
    }

    public Security getSecurity() {
        return security;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public Order getOrder() {
        return order;
    }

    public Point getPoint() {
        return point;
    }

    public static class Token {
        private String secret = "shared-secret-key";

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }
    }

    public static class Stock {
        private int shardCount = 10;
        private int maxFallbackAttempts = 3;

        public int getShardCount() {
            return shardCount;
        }

        public void setShardCount(int shardCount) {
            this.shardCount = shardCount;
        }

        public int getMaxFallbackAttempts() {
            return maxFallbackAttempts;
        }

        public void setMaxFallbackAttempts(int maxFallbackAttempts) {
            this.maxFallbackAttempts = maxFallbackAttempts;
        }
    }

    public static class Redis {
        private String host = "127.0.0.1";
        private int port = 6379;
        private String password = "";
        private int timeoutMs = 2000;

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    public static class Demo {
        private boolean runSequence = false;
        private boolean autoSeed = true;
        private long ticketId = 10086L;
        private int totalStock = 100;
        private long priceCent = 8800L;
        private long priceVersion = 12L;
        private long demoCouponId = 9001L;

        public boolean isRunSequence() {
            return runSequence;
        }

        public void setRunSequence(boolean runSequence) {
            this.runSequence = runSequence;
        }

        public boolean isAutoSeed() {
            return autoSeed;
        }

        public void setAutoSeed(boolean autoSeed) {
            this.autoSeed = autoSeed;
        }

        public long getTicketId() {
            return ticketId;
        }

        public void setTicketId(long ticketId) {
            this.ticketId = ticketId;
        }

        public int getTotalStock() {
            return totalStock;
        }

        public void setTotalStock(int totalStock) {
            this.totalStock = totalStock;
        }

        public long getPriceCent() {
            return priceCent;
        }

        public void setPriceCent(long priceCent) {
            this.priceCent = priceCent;
        }

        public long getPriceVersion() {
            return priceVersion;
        }

        public void setPriceVersion(long priceVersion) {
            this.priceVersion = priceVersion;
        }

        public long getDemoCouponId() {
            return demoCouponId;
        }

        public void setDemoCouponId(long demoCouponId) {
            this.demoCouponId = demoCouponId;
        }
    }

    public static class Mq {
        private boolean syncMode = true;
        private int paymentTimeoutSeconds = 600;
        /** 开发计划阶段 2：库存路径半消息（本地 Redis 模拟，生产换 RocketMQ 事务消息） */
        private boolean useHalfMessage = true;

        public boolean isSyncMode() {
            return syncMode;
        }

        public void setSyncMode(boolean syncMode) {
            this.syncMode = syncMode;
        }

        public int getPaymentTimeoutSeconds() {
            return paymentTimeoutSeconds;
        }

        public void setPaymentTimeoutSeconds(int paymentTimeoutSeconds) {
            this.paymentTimeoutSeconds = paymentTimeoutSeconds;
        }

        public boolean isUseHalfMessage() {
            return useHalfMessage;
        }

        public void setUseHalfMessage(boolean useHalfMessage) {
            this.useHalfMessage = useHalfMessage;
        }
    }

    public static class Reconcile {
        private boolean enabled = false;
        private long ticketId = 10086L;
        private String cron = "0 0/5 * * * ?";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getTicketId() {
            return ticketId;
        }

        public void setTicketId(long ticketId) {
            this.ticketId = ticketId;
        }

        public String getCron() {
            return cron;
        }

        public void setCron(String cron) {
            this.cron = cron;
        }
    }

    public static class Security {
        /** Gateway → Pod HMAC 内网凭证，禁止与 token.secret 混用 */
        private String gatewayInternalSecret = "gateway-internal-secret-change-me";
        /** /api/admin/* 鉴权 Key */
        private String adminApiKey = "demo-admin-key-change-me";

        public String getGatewayInternalSecret() {
            return gatewayInternalSecret;
        }

        public void setGatewayInternalSecret(String gatewayInternalSecret) {
            this.gatewayInternalSecret = gatewayInternalSecret;
        }

        public String getAdminApiKey() {
            return adminApiKey;
        }

        public void setAdminApiKey(String adminApiKey) {
            this.adminApiKey = adminApiKey;
        }
    }

    public static class Outbox {
        private long dispatchIntervalMs = 1000L;

        public long getDispatchIntervalMs() {
            return dispatchIntervalMs;
        }

        public void setDispatchIntervalMs(long dispatchIntervalMs) {
            this.dispatchIntervalMs = dispatchIntervalMs;
        }
    }

    public static class Order {
        /** 订单结果快照 TTL（秒），短轮询只读 */
        private int snapshotTtlSeconds = 600;

        public int getSnapshotTtlSeconds() {
            return snapshotTtlSeconds;
        }

        public void setSnapshotTtlSeconds(int snapshotTtlSeconds) {
            this.snapshotTtlSeconds = snapshotTtlSeconds;
        }
    }

    public static class Point {
        private long pointsPerYuan = 1;
        private long minPoints = 10;

        public long getPointsPerYuan() {
            return pointsPerYuan;
        }

        public void setPointsPerYuan(long pointsPerYuan) {
            this.pointsPerYuan = pointsPerYuan;
        }

        public long getMinPoints() {
            return minPoints;
        }

        public void setMinPoints(long minPoints) {
            this.minPoints = minPoints;
        }
    }
}

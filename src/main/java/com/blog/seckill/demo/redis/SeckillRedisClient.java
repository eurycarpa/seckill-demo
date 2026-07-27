package com.blog.seckill.demo.redis;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.redisson.Redisson;
import org.redisson.api.RBucket;
import org.redisson.api.RMap;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.api.options.KeysScanOptions;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.blog.seckill.demo.config.SeckillProperties;
import com.blog.seckill.demo.stock.ShardRouter;

/**
 * 秒杀场景 Redis 访问层 —— 基于 Redisson，Lua 脚本通过 {@link RScript} 执行。
 */
@Component
public class SeckillRedisClient implements AutoCloseable {

    private static final int OUTBOX_SCAN_LIMIT = 200;

    @Autowired
    private SeckillProperties properties;

    private RedissonClient redisson;
    private String deductSha;
    private String restoreSha;
    private String enqueueOutboxSha;
    private String updatePriceSha;

    @jakarta.annotation.PostConstruct
    public void init() {
        SeckillProperties.Redis redisConfig = properties.getRedis();
        Config config = new Config();
        config.setCodec(org.redisson.client.codec.StringCodec.INSTANCE);
        org.redisson.config.SingleServerConfig server = config.useSingleServer()
                .setAddress("redis://" + redisConfig.getHost() + ":" + redisConfig.getPort())
                .setConnectTimeout(redisConfig.getTimeoutMs())
                .setTimeout(redisConfig.getTimeoutMs())
                .setConnectionPoolSize(200)
                .setConnectionMinimumIdleSize(50);

        String password = redisConfig.getPassword();
        if (password != null && !password.isBlank()) {
            server.setPassword(password);
        }

        this.redisson = Redisson.create(config);
        RScript script = redisson.getScript();
        this.deductSha = script.scriptLoad(readClasspath("/lua/deduct.lua"));
        this.restoreSha = script.scriptLoad(readClasspath("/lua/restore.lua"));
        this.enqueueOutboxSha = script.scriptLoad(readClasspath("/lua/enqueue_outbox.lua"));
        this.updatePriceSha = script.scriptLoad(readClasspath("/lua/update_price.lua"));
    }

    public void ping() {
        try {
            redisson.getKeys().count();
        } catch (Exception e) {
            throw new IllegalStateException("Redis 连接失败，请检查服务是否启动", e);
        }
    }

    public RedissonClient getRedissonClient() {
        return redisson;
    }

    public List<Long> executeDeduct(
            String remainKey,
            String shardKey,
            String priceKey,
            String versionKey,
            String pendingKey,
            String cancelDoneKey,
            String passengerKey,
            String couponKey,
            String orderNo,
            int shardId,
            long priceVersion,
            long passengerId,
            long ticketId,
            String couponId) {
        List<Object> keys = new ArrayList<>();
        keys.add(remainKey);
        keys.add(shardKey);
        keys.add(priceKey);
        keys.add(versionKey);
        keys.add(pendingKey);
        keys.add(cancelDoneKey);
        keys.add(passengerKey);
        keys.add(couponKey == null ? "" : couponKey);

        List<Object> raw = redisson.getScript().evalSha(
                RScript.Mode.READ_WRITE,
                deductSha,
                RScript.ReturnType.MULTI,
                keys,
                orderNo,
                String.valueOf(shardId),
                String.valueOf(priceVersion),
                String.valueOf(passengerId),
                String.valueOf(ticketId),
                couponId == null ? "" : couponId);
        if (raw == null || raw.size() < 4) {
            throw new IllegalStateException("deduct.lua 返回值异常: " + raw);
        }
        return raw.stream()
                .map(v -> ((Number) v).longValue())
                .collect(Collectors.toList());
    }

    public long executeRestore(String remainKey, String shardKey, String pendingKey, String cancelDoneKey) {
        Long result = redisson.getScript().evalSha(
                RScript.Mode.READ_WRITE,
                restoreSha,
                RScript.ReturnType.INTEGER,
                Arrays.asList(remainKey, shardKey, pendingKey, cancelDoneKey));
        return result == null ? -1L : result;
    }

    /**
     * Outbox 原子入队：mq_sent + outbox 载荷（创单 + 延迟取消时间）一次写入。
     *
     * @return 1=新入队，0=幂等跳过
     */
    public int enqueueOutbox(String orderNo, String payloadJson, long cancelAtEpochSeconds, int ttlSeconds) {
        Long result = redisson.getScript().evalSha(
                RScript.Mode.READ_WRITE,
                enqueueOutboxSha,
                RScript.ReturnType.INTEGER,
                Arrays.asList(
                        ShardRouter.mqSentKey(orderNo),
                        ShardRouter.outboxKey(orderNo)),
                payloadJson,
                String.valueOf(cancelAtEpochSeconds),
                String.valueOf(ttlSeconds));
        return result == null ? 0 : result.intValue();
    }

    public Map<String, String> getOutboxEntry(String orderNo) {
        RMap<String, String> map = redisson.getMap(ShardRouter.outboxKey(orderNo));
        return map.readAllMap();
    }

    public void updateOutboxStatus(String orderNo, String status) {
        redisson.getMap(ShardRouter.outboxKey(orderNo)).put("status", status);
    }

    public void markOutboxCancelScheduled(String orderNo) {
        RMap<String, String> map = redisson.getMap(ShardRouter.outboxKey(orderNo));
        map.put("cancel_scheduled", "1");
    }

    /** 扫描 outbox:* 并提取 orderNo（示例代码简化实现，生产应用 Stream / 索引） */
    public List<String> scanOutboxOrderNos() {
        return scanOrderNosByKeyPattern("outbox:*", "outbox:");
    }

    /** 扫描 pending:* 供对账任务使用 */
    public List<String> scanPendingOrderNos() {
        return scanOrderNosByKeyPattern("pending:*", "pending:");
    }

    private List<String> scanOrderNosByKeyPattern(String pattern, String prefix) {
        List<String> orderNos = new ArrayList<>();
        KeysScanOptions options = KeysScanOptions.defaults()
                .pattern(pattern)
                .limit(OUTBOX_SCAN_LIMIT);
        try (Stream<String> keys = redisson.getKeys().getKeysStream(options)) {
            keys.forEach(key -> {
                if (key.startsWith(prefix)) {
                    orderNos.add(key.substring(prefix.length()));
                }
            });
        }
        return orderNos;
    }

    /**
     * CAS 原子改价。
     *
     * @return newVersion；版本冲突时返回 -1
     */
    public long executeUpdatePrice(long ticketId, long newPrice, long expectedVersion) {
        List<Object> raw = redisson.getScript().evalSha(
                RScript.Mode.READ_WRITE,
                updatePriceSha,
                RScript.ReturnType.MULTI,
                Arrays.asList(
                        ShardRouter.priceKey(ticketId),
                        ShardRouter.priceVersionKey(ticketId)),
                String.valueOf(newPrice),
                String.valueOf(expectedVersion));
        if (raw == null || raw.size() < 2) {
            throw new IllegalStateException("update_price.lua 返回值异常: " + raw);
        }
        long ok = ((Number) raw.get(0)).longValue();
        long version = ((Number) raw.get(1)).longValue();
        return ok == 1 ? version : -1L;
    }

    public long getLong(String key, long defaultValue) {
        RBucket<String> bucket = redisson.getBucket(key);
        String v = bucket.get();
        if (v == null) {
            return defaultValue;
        }
        return Long.parseLong(v);
    }

    public boolean setIfAbsent(String key, String value, int expireSeconds) {
        return redisson.getBucket(key).setIfAbsent(value, Duration.ofSeconds(expireSeconds));
    }

    public void setString(String key, String value) {
        redisson.getBucket(key).set(value);
    }

    public Map<String, String> hashGetAll(String key) {
        RMap<String, String> map = redisson.getMap(key);
        return map.readAllMap();
    }

    public void del(String... keys) {
        if (keys.length == 0) {
            return;
        }
        redisson.getKeys().delete(keys);
    }

    public long deleteByPattern(String pattern) {
        return redisson.getKeys().deleteByPattern(pattern);
    }

    public void publish(String channel, String message) {
        redisson.getTopic(channel).publish(message);
    }

    public long decr(String key) {
        return redisson.getAtomicLong(key).decrementAndGet();
    }

    public void hashPutAll(String key, Map<String, String> map) {
        redisson.getMap(key).putAll(map);
    }

    public void expire(String key, int seconds) {
        redisson.getKeys().expire(key, seconds, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static String readClasspath(String path) {
        try (InputStream in = SeckillRedisClient.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("找不到 Lua 脚本: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 Lua 脚本失败: " + path, e);
        }
    }

    @Override
    public void close() {
        redisson.shutdown();
    }
}

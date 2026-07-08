-- ============================================================================
-- Outbox Pattern：原子写入「MQ 已投递标记 + 创单/延迟取消载荷」
-- ============================================================================
-- KEYS[1] = mq_sent:{orderNo}
-- KEYS[2] = outbox:{orderNo}
-- ARGV[1] = payload（OrderContext JSON）
-- ARGV[2] = cancel_at（Unix 秒）
-- ARGV[3] = ttl 秒
--
-- 返回：1=本次新入队，0=此前已入队（幂等跳过）

if redis.call('EXISTS', KEYS[1]) == 1 then
    return 0
end

redis.call('SET', KEYS[1], '1', 'EX', ARGV[3])
redis.call('HSET', KEYS[2],
    'payload', ARGV[1],
    'status', 'PENDING',
    'cancel_at', ARGV[2],
    'cancel_scheduled', '0')
redis.call('EXPIRE', KEYS[2], ARGV[3])
return 1

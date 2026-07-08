-- ============================================================================
-- Redis Lua：单分片原子预扣脚本
-- ============================================================================
-- 对应博文 §四.2（Lua 原子扣减）、§四.3（全局 remain 哨兵）、§四.4（价格快照）
--
-- KEYS[1] remain, [2] shard, [3] price, [4] version, [5] pending, [6] cancel_done
-- KEYS[7] passenger:{ticketId}:{passengerId}  观演人场次去重（§五.2 前置）
--
-- ARGV[1] orderNo, [2] shardId, [3] expectedVersion, [4] passengerId, [5] ticketId

local remainKey    = KEYS[1]
local shardKey     = KEYS[2]
local priceKey     = KEYS[3]
local versionKey   = KEYS[4]
local pendingKey   = KEYS[5]
local cancelKey    = KEYS[6]
local passengerKey = KEYS[7]

local orderNo      = ARGV[1]
local shardId      = ARGV[2]
local expectedVersion = tonumber(ARGV[3] or '0')
local passengerId  = ARGV[4]
local ticketId     = ARGV[5]

-- Step 0.00：校验价格版本
local currentVersion = tonumber(redis.call('GET', versionKey) or '0')
if expectedVersion ~= currentVersion then
    return {-3, -1, 0, 0}
end

-- Step 0.0：已取消订单拒绝重放
if redis.call('EXISTS', cancelKey) == 1 then
    return {-2, -1, 0, 0}
end

-- Step 0.05：观演人场次去重（一人一票前置，避免先扣后回补风暴）
if redis.call('EXISTS', passengerKey) == 1 then
    return {-4, -1, 0, 0}
end

-- Step 0：幂等 — 已成功预扣
if redis.call('EXISTS', pendingKey) == 1 then
    local shard = tonumber(redis.call('HGET', pendingKey, 'shard_id') or '-1')
    local price = tonumber(redis.call('HGET', pendingKey, 'snapshot_price') or '0')
    local version = tonumber(redis.call('HGET', pendingKey, 'price_version') or '0')
    return {1, shard, price, version}
end

-- Step 1：全局 remain
local remain = tonumber(redis.call('GET', remainKey) or '0')
if remain <= 0 then
    return {0, -1, 0, 0}
end

-- Step 2：本分片库存
local shardStock = tonumber(redis.call('GET', shardKey) or '0')
if shardStock <= 0 then
    return {-1, tonumber(shardId), 0, 0}
end

-- Step 3：原子扣减
redis.call('DECR', shardKey)
redis.call('DECR', remainKey)

-- Step 4：价格快照
local price = tonumber(redis.call('GET', priceKey) or '0')
local version = tonumber(redis.call('GET', versionKey) or '0')

-- Step 5：pending + 观演人占位
redis.call('HSET', pendingKey,
    'shard_id', shardId,
    'snapshot_price', price,
    'price_version', version,
    'ticket_id', ticketId,
    'passenger_id', passengerId)
redis.call('EXPIRE', pendingKey, 86400)
redis.call('SET', passengerKey, orderNo, 'EX', 86400)

-- Step 6：返回成功
return {1, tonumber(shardId), price, version,
    tonumber(redis.call('GET', remainKey) or '0'),
    tonumber(redis.call('GET', shardKey) or '0')}

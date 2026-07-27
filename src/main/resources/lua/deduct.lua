-- KEYS[1] remain, [2] shard, [3] price, [4] version, [5] pending, [6] cancel_done
-- KEYS[7] passenger, [8] coupon_state (optional; empty string ARGV[6] skips)
-- ARGV[1] orderNo, [2] shardId, [3] expectedVersion, [4] passengerId, [5] ticketId, [6] couponId

local remainKey    = KEYS[1]
local shardKey     = KEYS[2]
local priceKey     = KEYS[3]
local versionKey   = KEYS[4]
local pendingKey   = KEYS[5]
local cancelKey    = KEYS[6]
local passengerKey = KEYS[7]
local couponKey    = KEYS[8]

local orderNo      = ARGV[1]
local shardId      = ARGV[2]
local expectedVersion = tonumber(ARGV[3] or '0')
local passengerId  = ARGV[4]
local ticketId     = ARGV[5]
local couponId     = ARGV[6] or ''

local currentVersion = tonumber(redis.call('GET', versionKey) or '0')
if expectedVersion ~= currentVersion then
    return {-3, -1, 0, 0}
end

if redis.call('EXISTS', cancelKey) == 1 then
    return {-2, -1, 0, 0}
end

if redis.call('EXISTS', passengerKey) == 1 then
    return {-4, -1, 0, 0}
end

if redis.call('EXISTS', pendingKey) == 1 then
    local shard = tonumber(redis.call('HGET', pendingKey, 'shard_id') or '-1')
    local price = tonumber(redis.call('HGET', pendingKey, 'snapshot_price') or '0')
    local version = tonumber(redis.call('HGET', pendingKey, 'price_version') or '0')
    return {1, shard, price, version}
end

if couponId ~= '' and couponKey ~= '' then
    local state = redis.call('GET', couponKey)
    if state ~= 'AVAILABLE' then
        return {-5, -1, 0, 0}
    end
end

local remain = tonumber(redis.call('GET', remainKey) or '0')
if remain <= 0 then
    return {0, -1, 0, 0}
end

local shardStock = tonumber(redis.call('GET', shardKey) or '0')
if shardStock <= 0 then
    return {-1, tonumber(shardId), 0, 0}
end

redis.call('DECR', shardKey)
redis.call('DECR', remainKey)

local price = tonumber(redis.call('GET', priceKey) or '0')
local version = tonumber(redis.call('GET', versionKey) or '0')

if couponId ~= '' and couponKey ~= '' then
    redis.call('SET', couponKey, 'LOCKED:' .. orderNo)
end

redis.call('HSET', pendingKey,
    'shard_id', shardId,
    'snapshot_price', price,
    'price_version', version,
    'ticket_id', ticketId,
    'passenger_id', passengerId,
    'coupon_id', couponId)
redis.call('EXPIRE', pendingKey, 86400)
redis.call('SET', passengerKey, orderNo, 'EX', 86400)

return {1, tonumber(shardId), price, version,
    tonumber(redis.call('GET', remainKey) or '0'),
    tonumber(redis.call('GET', shardKey) or '0')}

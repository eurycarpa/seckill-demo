-- ============================================================================
-- Redis Lua：超时取消 / 死信补偿 —— 原子回补库存（§五.3 / §六.2）
-- ============================================================================
-- KEYS[1] remain, [2] shard, [3] pending, [4] cancel_done
-- 返回：1=本次已回补，0=此前已回补，-1=pending 缺失

local cancelKey = KEYS[4]
if redis.call('EXISTS', cancelKey) == 1 then
    return 0
end

local pendingKey = KEYS[3]
if redis.call('EXISTS', pendingKey) == 0 then
    return -1
end

local ticketId = redis.call('HGET', pendingKey, 'ticket_id')
local passengerId = redis.call('HGET', pendingKey, 'passenger_id')

redis.call('INCRBY', KEYS[2], 1)
redis.call('INCR', KEYS[1])
redis.call('DEL', pendingKey)

if ticketId and passengerId then
    redis.call('DEL', 'passenger:' .. ticketId .. ':' .. passengerId)
end

redis.call('SETEX', cancelKey, 86400, '1')
return 1

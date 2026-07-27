-- KEYS[1] remain, [2] shard, [3] pending, [4] cancel_done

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
local couponId = redis.call('HGET', pendingKey, 'coupon_id')

redis.call('INCRBY', KEYS[2], 1)
redis.call('INCR', KEYS[1])
redis.call('DEL', pendingKey)

if ticketId and passengerId then
    redis.call('DEL', 'passenger:' .. ticketId .. ':' .. passengerId)
end

if couponId and couponId ~= '' and ticketId then
    redis.call('SET', 'ticket:' .. ticketId .. ':coupon:' .. couponId, 'AVAILABLE')
end

redis.call('SETEX', cancelKey, 86400, '1')
return 1

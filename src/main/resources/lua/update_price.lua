-- ============================================================================
-- 原子改价：CAS 递增 price_version 并写入新 price（§四.4）
-- ============================================================================
-- KEYS[1] = ticket:{id}:price
-- KEYS[2] = ticket:{id}:price_version
-- ARGV[1] = newPrice（分）
-- ARGV[2] = expectedVersion
--
-- 返回：{1, newVersion} 成功；{0, currentVersion} 版本冲突

local currentVersion = tonumber(redis.call('GET', KEYS[2]) or '0')
local expected = tonumber(ARGV[2] or '0')
if currentVersion ~= expected then
    return {0, currentVersion}
end

local newVersion = currentVersion + 1
redis.call('SET', KEYS[1], ARGV[1])
redis.call('SET', KEYS[2], tostring(newVersion))
return {1, newVersion}

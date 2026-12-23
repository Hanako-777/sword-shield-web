-- 1. 使用 Redis 时间计算当前 RT 创建时间及固定绝对期限。
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local absExpiresAt = now + tonumber(ARGV[4])
local expiresAt = math.min(now + tonumber(ARGV[3]), absExpiresAt)

-- 2. 在同一次脚本执行中保存会话并设置期限，避免出现没有 TTL 的会话。
redis.call('HSET', KEYS[1], 'userId', ARGV[1], 'currentRefreshHash', ARGV[2],
    'currentCreatedAt', tostring(now), 'absExpiresAt', tostring(absExpiresAt))
redis.call('PEXPIREAT', KEYS[1], expiresAt)

return expiresAt - now

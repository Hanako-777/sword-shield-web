-- 1. 重新读取会话，以脚本执行时的状态及 Redis 时间为准。
local session = redis.call('HMGET', KEYS[1], 'currentRefreshHash', 'currentCreatedAt', 'absExpiresAt')
local current = session[1]
if not current then
    return {'SESSION_GONE', '0'}
end
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local createdAt = tonumber(session[2])
local absExpiresAt = tonumber(session[3])
local idleLifetime = tonumber(ARGV[4])
local age = now - createdAt
if now >= absExpiresAt or age >= idleLifetime then
    redis.call('DEL', KEYS[1])
    return {'SESSION_GONE', '0'}
end

-- 2. 未知凭证不能撤销会话，即使对方知道 sid 或账号已禁用。
local isCurrent = current == ARGV[1]
local isPrevious = current == ARGV[2]
if not isCurrent and not isPrevious and redis.call('EXISTS', KEYS[2]) == 0 then
    return {'INVALID', '0'}
end
if ARGV[3] ~= '1' then
    redis.call('DEL', KEYS[1])
    return {'ACCOUNT_UNAVAILABLE', '0'}
end

-- 3. 当前凭证达到最小轮换间隔后，保存历史并更新会话期限。
if isCurrent then
    if age < 20000 then
        return {'AT_ONLY', '0'}
    end
    local expiresAt = math.min(now + idleLifetime, absExpiresAt)
    local remaining = expiresAt - now
    redis.call('SET', KEYS[2], '1', 'PXAT', expiresAt)
    redis.call('HSET', KEYS[1], 'currentRefreshHash', ARGV[2], 'currentCreatedAt', tostring(now))
    redis.call('PEXPIREAT', KEYS[1], expiresAt)
    return {'ROTATED', tostring(remaining)}
end

-- 4. 十秒内恢复同一个当前凭证，保留其原始期限和创建时间。
if isPrevious and age < 10000 then
    return {'RECOVERED', tostring(redis.call('PTTL', KEYS[1]))}
end

-- 5. 已消费的凭证超出允许恢复范围，撤销当前刷新会话。
redis.call('DEL', KEYS[1])
return {'REPLAY', '0'}

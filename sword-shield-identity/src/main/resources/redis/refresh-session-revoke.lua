-- 1. 只有当前凭证或已消费的历史凭证能证明会话归属。
local current = redis.call('HGET', KEYS[1], 'currentRefreshHash')
if current and (current == ARGV[1] or redis.call('EXISTS', KEYS[2]) == 1) then
    return redis.call('DEL', KEYS[1])
end
return 0

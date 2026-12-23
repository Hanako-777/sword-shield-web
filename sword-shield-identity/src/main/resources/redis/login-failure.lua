-- 首次错误开启统计窗口；达到锁定阈值时重新设置过期时间。
local count = redis.call('INCR', KEYS[1])
if count == tonumber(ARGV[1]) then
    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3]))
elseif count == 1 then
    redis.call('EXPIRE', KEYS[1], tonumber(ARGV[2]))
end
return count

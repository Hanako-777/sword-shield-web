-- 第一次请求开启一分钟窗口，递增与过期设置在同一条脚本中完成。
local count = redis.call('INCR', KEYS[1])
if count == 1 then
    redis.call('EXPIRE', KEYS[1], 60)
end
return count

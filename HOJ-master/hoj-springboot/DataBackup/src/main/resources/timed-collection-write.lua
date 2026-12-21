local key, command, seconds = KEYS[1], ARGV[1], ARGV[2]
local types = { SADD = 'set', RPUSH = 'list', HSET = 'hash' }
local kind = redis.call('TYPE', key).ok
if not types[command] or (kind ~= 'none' and kind ~= types[command]) then
    return redis.error_reply('WRONGTYPE Invalid collection type')
end
if #ARGV == 2 then
    if command == 'HSET' and kind == 'hash' then
        return redis.call('EXPIRE', key, seconds)
    end
    return nil
end

-- Lua 不会自动回滚，先让 Redis 拒绝不可用的过期命令。新键在首次写入后设置有效期。
local previous = redis.call('PTTL', key)
local existed = redis.call('EXPIRE', key, seconds)
local added = 0
-- 限制 unpack 的栈占用，偶数步长保持哈希字段和值成对。
for first = 3, #ARGV, 1024 do
    local result = redis.pcall(command, key, unpack(ARGV, first, math.min(first + 1023, #ARGV)))
    if type(result) == 'table' and result.err then
        if previous == -1 then
            redis.call('PERSIST', key)
        elseif previous >= 0 then
            redis.call('PEXPIRE', key, math.max(1, previous))
        elseif first > 3 then
            redis.call('DEL', key)
        end
        return result
    end
    if first == 3 and existed == 0 then
        redis.call('EXPIRE', key, seconds)
    end
    if command == 'SADD' then
        added = added + result
    end
end
return added

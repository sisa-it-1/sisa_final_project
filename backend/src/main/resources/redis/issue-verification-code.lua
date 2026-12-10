local key = KEYS[1]
local codeHash = ARGV[1]
local ttlMillis = tonumber(ARGV[2])

local currentHash = redis.call('HGET', key, 'codeHash')

if currentHash and currentHash == codeHash then
    return 0
end

redis.call('DEL', key)

redis.call(
    'HSET',
    key,
    'codeHash', codeHash,
    'attempts', '0'
)

redis.call('PEXPIRE', key, ttlMillis)

return 1

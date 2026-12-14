local key = KEYS[1]
local cooldownKey = KEYS[2]
local resendCountKey = KEYS[3]

local codeHash = ARGV[1]
local ttlMillis = tonumber(ARGV[2])
local cooldownMillis = tonumber(ARGV[3])

local function isPositiveInteger(value)
    return value
        and value > 0
        and value == math.floor(value)
        and value <= 9007199254740991
end

if not codeHash
    or string.len(codeHash) ~= 64
    or not string.match(codeHash, '^[0-9a-f]+$') then
    return redis.error_reply('Invalid verification code hash')
end

if not isPositiveInteger(ttlMillis)
    or not isPositiveInteger(cooldownMillis) then
    return redis.error_reply('Invalid verification expiration settings')
end

if redis.call('EXISTS', key, cooldownKey, resendCountKey) > 0 then
    return 0
end

redis.call(
    'HSET',
    key,
    'codeHash', codeHash,
    'attempts', '0'
)

redis.call('PEXPIRE', key, ARGV[2])

redis.call(
    'SET',
    cooldownKey,
    '1',
    'PX',
    ARGV[3]
)

return 1

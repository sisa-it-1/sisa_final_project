local key = KEYS[1]
local cooldownKey = KEYS[2]
local resendCountKey = KEYS[3]

local codeHash = ARGV[1]
local ttlMillis = tonumber(ARGV[2])
local cooldownMillis = tonumber(ARGV[3])
local resendWindowMillis = tonumber(ARGV[4])
local maxResends = tonumber(ARGV[5])

local function isPositiveInteger(value)
    return value
        and value > 0
        and value == math.floor(value)
        and value <= 9007199254740991
end

local function isValidHash(value)
    return value
        and string.len(value) == 64
        and string.match(value, '^[0-9a-f]+$')
end

local function isNonNegativeIntegerString(value)
    return value
        and (value == '0'
            or string.match(value, '^[1-9][0-9]*$'))
end

-- Validate arguments before modifying Redis data.

if not isValidHash(codeHash) then
    return redis.error_reply('Invalid verification code hash')
end

if not isPositiveInteger(ttlMillis)
    or not isPositiveInteger(cooldownMillis)
    or not isPositiveInteger(resendWindowMillis)
    or not isPositiveInteger(maxResends) then
    return redis.error_reply('Invalid verification resend settings')
end

-- Check cooldown.

local cooldownType = redis.call('TYPE', cooldownKey).ok

if cooldownType ~= 'none' then
    if cooldownType ~= 'string'
        or redis.call('GET', cooldownKey) ~= '1'
        or redis.call('PTTL', cooldownKey) < 0 then
        return redis.error_reply('Invalid verification cooldown state')
    end

    return 2
end

-- Check resend count.

local resendCountType = redis.call('TYPE', resendCountKey).ok
local resendCount = 0

if resendCountType ~= 'none' then
    if resendCountType ~= 'string' then
        return redis.error_reply('Invalid verification resend count type')
    end

    local storedCount = redis.call('GET', resendCountKey)

    if not isNonNegativeIntegerString(storedCount)
        or redis.call('PTTL', resendCountKey) < 0 then
        return redis.error_reply('Invalid verification resend count state')
    end

    resendCount = tonumber(storedCount)

    if not isPositiveInteger(resendCount) then
        return redis.error_reply('Invalid verification resend count value')
    end
end

if resendCount >= maxResends then
    return 3
end

-- Check existing verification data.

local verificationType = redis.call('TYPE', key).ok

if verificationType ~= 'none' then
    if verificationType ~= 'hash' then
        return redis.error_reply('Invalid email verification type')
    end

    local currentHash = redis.call('HGET', key, 'codeHash')
    local attempts = redis.call('HGET', key, 'attempts')

    if not isValidHash(currentHash)
        or not isNonNegativeIntegerString(attempts)
        or redis.call('HLEN', key) ~= 2
        or redis.call('PTTL', key) < 0 then
        return redis.error_reply('Invalid email verification state')
    end

    if currentHash == codeHash then
        return 1
    end
end

-- Save the new verification code.

redis.call(
    'HSET',
    key,
    'codeHash', codeHash,
    'attempts', '0'
)

redis.call('PEXPIRE', key, ARGV[2])

-- Set the new cooldown.

redis.call(
    'SET',
    cooldownKey,
    '1',
    'PX',
    ARGV[3]
)

-- Update the resend count.
-- The expiration is set only for the first successful resend.

if resendCount == 0 then
    redis.call(
        'SET',
        resendCountKey,
        '1',
        'PX',
        ARGV[4]
    )
else
    redis.call('INCR', resendCountKey)
end

return 0

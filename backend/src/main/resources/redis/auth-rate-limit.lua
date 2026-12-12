local key = KEYS[1]

local maxRequestsArgument = ARGV[1]
local windowMillisArgument = ARGV[2]

local MAX_SAFE_INTEGER = 9007199254740991
local MAX_REQUEST_COUNT = 2147483647

local function isPositiveIntegerString(value)
    return value
        and string.match(value, '^[1-9][0-9]*$')
end

local function parsePositiveInteger(value, maximum)
    if not isPositiveIntegerString(value) then
        return nil
    end

    local number = tonumber(value)

    if not number
        or number <= 0
        or number ~= math.floor(number)
        or number > maximum then
        return nil
    end

    return number
end

-- Validate arguments before modifying Redis data.

if #KEYS ~= 1 or #ARGV ~= 2 then
    return redis.error_reply('Invalid rate limit arguments')
end

if not key or key == '' then
    return redis.error_reply('Invalid rate limit key')
end

local maxRequests =
    parsePositiveInteger(
        maxRequestsArgument,
        MAX_REQUEST_COUNT
    )

local windowMillis =
    parsePositiveInteger(
        windowMillisArgument,
        MAX_SAFE_INTEGER
    )

if not maxRequests or not windowMillis then
    return redis.error_reply('Invalid rate limit settings')
end

-- Check the existing key type.

local keyType = redis.call('TYPE', key).ok

-- First request in a new fixed window.

if keyType == 'none' then

    redis.call(
        'SET',
        key,
        '1',
        'PX',
        windowMillisArgument
    )

    return 0
end

-- Reject unexpected Redis data types.

if keyType ~= 'string' then
    return redis.error_reply('Invalid rate limit key type')
end

-- Validate the current request count.

local storedCount = redis.call('GET', key)

local currentCount =
    parsePositiveInteger(
        storedCount,
        MAX_REQUEST_COUNT
    )

if not currentCount then
    return redis.error_reply('Invalid rate limit request count')
end

-- Validate the expiration.

local remainingMillis = redis.call('PTTL', key)

if remainingMillis < 0
    or remainingMillis > MAX_SAFE_INTEGER then
    return redis.error_reply('Invalid rate limit expiration')
end

-- Reject requests after reaching the limit.
-- Do not modify the counter or extend the expiration.

if currentCount >= maxRequests then

    return math.max(remainingMillis, 1)
end

-- Increment the counter while preserving the expiration.

redis.call('INCR', key)

return 0

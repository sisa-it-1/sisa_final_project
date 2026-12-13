local key = KEYS[1]

local ttl = redis.call('PTTL', key)

if ttl == -2 or ttl == 0 then
    return 'MISSING'
end

if ttl == -1 then
    return redis.error_reply(
        'Refresh token expiration is missing.'
    )
end

if ttl < 0 then
    return redis.error_reply(
        'Invalid refresh token TTL.'
    )
end

local value = redis.call('GET', key)

if not value then
    return 'MISSING'
end

return 'FOUND:' .. value

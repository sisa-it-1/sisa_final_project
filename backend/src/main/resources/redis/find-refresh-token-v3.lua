if #KEYS ~= 2 or #ARGV ~= 0 or KEYS[1] == KEYS[2] then
    return redis.error_reply('Invalid refresh token lookup arguments.')
end

local token_ttl = redis.call('PTTL', KEYS[1])
if token_ttl == -2 or token_ttl == 0 then
    return 'MISSING'
end
if token_ttl < 0 then
    return redis.error_reply('Invalid refresh token expiration.')
end

local family_ttl = redis.call('PTTL', KEYS[2])
if family_ttl <= 0 then
    return redis.error_reply('Invalid refresh family expiration.')
end

-- GET rejects wrong Redis data types. The Java v3 codec validates every field,
-- including the authentication scope and tenant ID.
local token = redis.call('GET', KEYS[1])
local family = redis.call('GET', KEYS[2])
if not token or not family or #token > 256 or #family > 256 then
    return redis.error_reply('Invalid refresh token lookup records.')
end

local token_expiry = redis.call('PEXPIRETIME', KEYS[1])
local family_expiry = redis.call('PEXPIRETIME', KEYS[2])
if token_expiry <= 0 or family_expiry <= 0 then
    return redis.error_reply('Invalid refresh token lookup expiration.')
end

return table.concat({
    'FOUND', token, family,
    string.format('%.0f', token_expiry),
    string.format('%.0f', family_expiry)
}, '\n')

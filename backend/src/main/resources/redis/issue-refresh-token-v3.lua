if #KEYS ~= 2 or #ARGV ~= 3 or KEYS[1] == KEYS[2] then
    return redis.error_reply('Invalid refresh token issue arguments.')
end

local token = ARGV[1]
local family = ARGV[2]
local expiry = ARGV[3]

local function valid_uuid(value)
    if not value or #value ~= 36 then
        return false
    end
    local a, b, c, d, e = string.match(value,
        '^([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)$')
    return a ~= nil and #a == 8 and #b == 4 and #c == 4 and #d == 4 and #e == 12
end

local function parse_millis(value)
    if not value or #value > 15 or not string.match(value, '^%d+$')
        or (#value > 1 and string.sub(value, 1, 1) == '0') then
        return nil
    end
    local number = tonumber(value)
    if number > 253402300799999 then
        return nil
    end
    return number
end

local function valid_context(scope, tenant_id)
    if scope == 'ACCOUNT' then
        return tenant_id == '-'
    end
    if scope == 'TENANT' then
        return tenant_id
            and string.match(tenant_id, '^[1-9][0-9]*$') ~= nil
            and #tenant_id <= 19
            and (#tenant_id < 19
                or tenant_id <= '9223372036854775807')
    end
    return false
end

if #token > 256 or #family > 256 then
    return redis.error_reply('Invalid refresh token issue records.')
end

local token_family, token_state, issued_at, token_expiry =
    string.match(token, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
local user_id, family_id, family_state, current_hash, created_at, family_expiry, scope, tenant_id =
    string.match(family, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)$')

if not valid_context(scope, tenant_id)
    or not valid_uuid(family_id) or token_family ~= family_id
    or token_state ~= 'ACTIVE' or family_state ~= 'ACTIVE'
    or not user_id or not string.match(user_id, '^[1-9]%d*$')
    or #user_id > 19 or (#user_id == 19 and user_id > '9223372036854775807')
    or not current_hash or #current_hash ~= 64 or not string.match(current_hash, '^[0-9a-f]+$')
    or KEYS[1] ~= 'auth:refresh-token:v3:' .. current_hash
    or KEYS[2] ~= 'auth:refresh-family:v3:' .. family_id
    or issued_at ~= created_at or token_expiry ~= expiry or family_expiry ~= expiry then
    return redis.error_reply('Invalid refresh token issue records.')
end

local created = parse_millis(created_at)
local expires = parse_millis(expiry)
if not created or not expires or expires - created < 1000
    or expires - created > 604800000 or (expires - created) % 1000 ~= 0 then
    return redis.error_reply('Invalid refresh token issue lifetime.')
end

local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
if expires <= now then
    return 'EXPIRED'
end

if redis.call('EXISTS', KEYS[1]) ~= 0 then
    return 'TOKEN_COLLISION'
end
if redis.call('EXISTS', KEYS[2]) ~= 0 then
    return 'FAMILY_COLLISION'
end

-- A token without a matching family can never authorize a request.
-- Each SET includes its expiration; even an incomplete write is time bounded.
if not redis.call('SET', KEYS[1], token, 'NX', 'PXAT', expiry) then
    return redis.error_reply('Refresh token issue write failed.')
end
if not redis.call('SET', KEYS[2], family, 'NX', 'PXAT', expiry) then
    return redis.error_reply('Refresh family issue write failed.')
end
return 'SAVED'

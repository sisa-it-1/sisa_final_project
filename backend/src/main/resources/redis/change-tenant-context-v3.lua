-- Context-change contract: KEYS = old token, verified JWT family, new token.
-- ARGV = now, verified user, expected scope/id, target scope/id.
if #KEYS ~= 3 or #ARGV ~= 6 then
    return redis.error_reply('Invalid tenant context change arguments.')
end
local function invalid()
    return redis.error_reply('Invalid refresh token v3 state.')
end

local function valid_hash(value)
    return value and #value == 64 and string.match(value, '^[0-9a-f]+$') ~= nil
end

local function valid_uuid(value)
    if not value or #value ~= 36 then return false end
    local a, b, c, d, e = string.match(value,
        '^([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)%-([0-9a-f]+)$')
    return a ~= nil and #a == 8 and #b == 4 and #c == 4 and #d == 4 and #e == 12
end

local function millis(value)
    if not value or #value > 15 or not string.match(value, '^%d+$')
        or (#value > 1 and string.sub(value, 1, 1) == '0') then return nil end
    local n = tonumber(value)
    if n > 253402300799999 then return nil end
    return n
end

local function valid_user(value)
    return value and string.match(value, '^[1-9]%d*$') and #value <= 19
        and (#value < 19 or value <= '9223372036854775807')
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

local old_hash = string.match(KEYS[1], '^auth:refresh%-token:v3:([0-9a-f]+)$')
local expected_id = string.match(KEYS[2], '^auth:refresh%-family:v3:(.+)$')
local now = millis(ARGV[1])
local new_hash = string.match(KEYS[3], '^auth:refresh%-token:v3:([0-9a-f]+)$')
local expected_user, expected_scope, expected_tenant = ARGV[2], ARGV[3], ARGV[4]
local target_scope, target_tenant = ARGV[5], ARGV[6]
if not valid_hash(old_hash) or not valid_uuid(expected_id) or not now
    or not valid_hash(new_hash) or not valid_user(expected_user)
    or not valid_context(expected_scope, expected_tenant)
    or not valid_context(target_scope, target_tenant) then return invalid() end

local token_ttl = redis.call('PTTL', KEYS[1])
if token_ttl == -2 or token_ttl == 0 then return 'INVALID' end
if token_ttl < 0 then return invalid() end
local token = redis.call('GET', KEYS[1])
if not token or #token > 256 then return invalid() end
local token_id, token_state, issued, token_expiry =
    string.match(token, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
if not valid_uuid(token_id) then return invalid() end
-- KEYS[2] must be derived from the verified JWT sid, not the cookie.
-- Never read or revoke a different family on a cookie mismatch.
if token_id ~= expected_id then return 'INVALID' end
local family_ttl = redis.call('PTTL', KEYS[2])
if family_ttl <= 0 then return invalid() end
local family = redis.call('GET', KEYS[2])
if not family or #family > 256 then return invalid() end
local user, id, family_state, current, created, expiry, scope, tenant_id =
    string.match(family, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
local issued_ms = millis(issued)
local created_ms = millis(created)
local expires_ms = millis(expiry)
if not valid_context(scope, tenant_id)
    or token_id ~= expected_id or id ~= expected_id or not valid_user(user)
    or (token_state ~= 'ACTIVE' and token_state ~= 'USED')
    or (family_state ~= 'ACTIVE' and family_state ~= 'REVOKED')
    or not valid_hash(current) or not issued_ms or not created_ms or not expires_ms
    or token_expiry ~= expiry or issued_ms < created_ms or issued_ms >= expires_ms
    or expires_ms - created_ms < 1000 or expires_ms - created_ms > 604800000
    or (expires_ms - created_ms) % 1000 ~= 0
    or redis.call('PEXPIRETIME', KEYS[1]) ~= expires_ms
    or redis.call('PEXPIRETIME', KEYS[2]) ~= expires_ms then return invalid() end

-- Ownership must be checked before any possible mutation, including reuse.
if user ~= expected_user then return 'INVALID' end

local time = redis.call('TIME')
local redis_now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
if now >= expires_ms or redis_now >= expires_ms then return 'EXPIRED' end
if now < issued_ms then return 'INVALID' end
if family_state == 'REVOKED' then return 'REVOKED' end

-- A partial write must not be mistaken for a successful rotation or reuse.
if (token_state == 'ACTIVE' and current ~= old_hash)
    or (token_state == 'USED' and current == old_hash) then return invalid() end

local function revoke()
    local revoked = table.concat({user, id, 'REVOKED', current, created, expiry, scope, tenant_id}, '|')
    return redis.call('SET', KEYS[2], revoked, 'XX', 'KEEPTTL')
end
-- Same-family USED tokens retain strict reuse detection, even after a context change.
-- Reuse detection precedes context and candidate collision checks.
if token_state == 'USED' then
    if not revoke() then return invalid() end
    return 'REUSE_DETECTED'
end
-- Compare the verified JWT context with the live ACTIVE family before writes.
if scope ~= expected_scope or tenant_id ~= expected_tenant then return 'CONTEXT_CONFLICT' end
if redis.call('EXISTS', KEYS[3]) ~= 0 then return 'TOKEN_COLLISION' end

local used_token = table.concat({id, 'USED', issued, expiry}, '|')
local next_token = table.concat({id, 'ACTIVE', ARGV[1], expiry}, '|')
local next_family = table.concat({user, id, 'ACTIVE', new_hash, created, expiry, target_scope, target_tenant}, '|')

-- Lua is atomic with respect to other commands, but errors do not roll back.
-- Invalidate the old token first; publish the new current hash last.
if not redis.call('SET', KEYS[1], used_token, 'XX', 'KEEPTTL') then return invalid() end
if not redis.call('SET', KEYS[3], next_token, 'NX', 'PXAT', expiry) then return invalid() end
if not redis.call('SET', KEYS[2], next_family, 'XX', 'KEEPTTL') then return invalid() end
return table.concat({'ROTATED', next_token, next_family}, '\n')

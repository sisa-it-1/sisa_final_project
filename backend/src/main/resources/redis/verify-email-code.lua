local key = KEYS[1]
local submittedHash = ARGV[1]
local maxAttempts = tonumber(ARGV[2])

if redis.call('EXISTS', key) == 0 then
    return 2
end

local storedHash = redis.call('HGET', key, 'codeHash')
local attempts = tonumber(redis.call('HGET', key, 'attempts'))

if not storedHash or not attempts then
    return redis.error_reply('Invalid email verification state')
end

if attempts >= maxAttempts then
    return 3
end

if storedHash == submittedHash then
    redis.call('DEL', key)
    return 0
end

local updatedAttempts = redis.call(
    'HINCRBY',
    key,
    'attempts',
    1
)

if updatedAttempts >= maxAttempts then
    return 3
end

return 1

-- Google認証用Challengeを検証し、一回限りで消費する。
--
-- KEYS[1]: Challenge IDのハッシュを含むRedis Key
-- ARGV[1]: PurposeとNonce Hashを結合した期待値
--
-- 戻り値:
--   1: 正常に消費
--   0: 存在しない・期限切れ・不一致
--  -1: 不正な引数・Redisデータの異常

local KEY_PREFIX = "auth:google:challenge:v1:"
local MAX_TTL_MILLIS = 300000

local function valid_hash(hash)
    return type(hash) == "string"
        and #hash == 64
        and string.match(hash, "^[0-9a-f]+$") ~= nil
end

local function valid_record(value)
    if type(value) ~= "string" then
        return false
    end

    if #value ~= 69 and #value ~= 70 then
        return false
    end

    local purpose, nonce_hash =
        string.match(value, "^([A-Z]+):([0-9a-f]+)$")

    if purpose ~= "LOGIN" and purpose ~= "LINK" then
        return false
    end

    return valid_hash(nonce_hash)
end

-- 引数の数を検証する。
if #KEYS ~= 1 or #ARGV ~= 1 then
    return -1
end

local key = KEYS[1]
local expected_value = ARGV[1]

-- Google Challenge専用Keyのみを許可する。
if string.sub(key, 1, #KEY_PREFIX) ~= KEY_PREFIX then
    return -1
end

local challenge_id_hash =
    string.sub(key, #KEY_PREFIX + 1)

if not valid_hash(challenge_id_hash) then
    return -1
end

if not valid_record(expected_value) then
    return -1
end

-- Redisデータ型を検証する。
local key_type = redis.call("TYPE", key).ok

if key_type == "none" then
    return 0
end

if key_type ~= "string" then
    return -1
end

-- 有効期限が設定されていないChallengeは拒否する。
local ttl = redis.call("PTTL", key)

if ttl == -2 or ttl == 0 then
    return 0
end

if ttl < 0 or ttl > MAX_TTL_MILLIS then
    return -1
end

local stored_value = redis.call("GET", key)

if not stored_value then
    return 0
end

-- 不正なRedisデータを認証失敗と区別する。
if not valid_record(stored_value) then
    return -1
end

-- 不一致の場合は既存Challengeを変更しない。
if stored_value ~= expected_value then
    return 0
end

-- 一致するChallengeのみを原子的に消費する。
local deleted = redis.call("DEL", key)

if deleted == 1 then
    return 1
end

return 0

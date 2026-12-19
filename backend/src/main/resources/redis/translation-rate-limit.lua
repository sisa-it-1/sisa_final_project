-- 翻訳の呼び出し回数を利用者ごとに数える（固定ウィンドウ）
-- KEYS[1]: 利用者ごとのキー
-- ARGV[1]: 期間内に許可する回数
-- ARGV[2]: 期間（ミリ秒）
-- 戻り値: 1 = 許可, 0 = 上限を超えた

local maxRequests = tonumber(ARGV[1])
local windowMillis = tonumber(ARGV[2])

if #KEYS ~= 1 or KEYS[1] == '' then
    return redis.error_reply('Invalid translation rate limit key')
end

if not maxRequests or not windowMillis
    or maxRequests < 1 or windowMillis < 1
    or maxRequests ~= math.floor(maxRequests)
    or windowMillis ~= math.floor(windowMillis) then
    return redis.error_reply('Invalid translation rate limit settings')
end

local count = redis.call('INCR', KEYS[1])

-- 期間の最初の呼び出しで有効期限を付ける。期限のないキーが残っていた場合も付け直す
if count == 1 or redis.call('PTTL', KEYS[1]) < 0 then
    redis.call('PEXPIRE', KEYS[1], windowMillis)
end

if count > maxRequests then
    return 0
end

return 1

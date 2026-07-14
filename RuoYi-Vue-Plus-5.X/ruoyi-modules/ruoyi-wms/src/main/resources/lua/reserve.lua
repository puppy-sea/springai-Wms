-- ============================================================
-- reserve.lua  库存预占 (All-or-Nothing + R3 KEYS 防御 + A3 硬 fencing)
-- ============================================================
-- KEYS[i]   = stock:sku:{skuId}
-- ARGV[1]   = reservationId
-- ARGV[2]   = idempotentKey
-- ARGV[3]   = expireAt   (秒级时间戳; 0 不设 TTL)
-- ARGV[4]   = itemsJson  [{"skuId":123,"qty":3}, ...]
-- ARGV[5]   = ownerToken (A3 fencing: 当前实例 owner, 与 Redis idem:{idempotentKey}:owner 原子比对)
--
-- 返回 JSON (camelCase):
--   成功:   {code:0, reservationId, flowId, items:[{skuId,before,after,qty}]}
--   不足:   {code:1, reservationId, insufficient:{skuId,need,have}}
--   错配:   {code:2, err:"KEYS_ORDER_MISMATCH", i, expected, got, reservationId}
--   fencing失败: {code:3, err:"FENCING_FAILED"}  (被接管, 调用方须 abort+重试)
-- ============================================================

local reservationId = ARGV[1]
local idempotentKey = ARGV[2]
local expireAt = tonumber(ARGV[3])
local items = cjson.decode(ARGV[4])
local ownerToken = ARGV[5]
local prefix = 'stock:sku:'

-- A3 硬 fencing: DECRBY 前原子校验当前实例仍是 owner (check + 扣减同 Lua 原子, 消除 TOCTOU)
-- ownerToken 为空(测试/跳过)时不校验
if ownerToken and ownerToken ~= '' then
    local ownerKey = 'idem:' .. idempotentKey .. ':owner'
    local currentOwner = redis.call('GET', ownerKey)
    if currentOwner ~= ownerToken then
        return cjson.encode({ code = 3, err = 'FENCING_FAILED', currentOwner = currentOwner, myToken = ownerToken })
    end
end

-- R3 防御性校验: KEYS[i] 必须等于 stock:sku:{items[i].skuId}
for i, it in ipairs(items) do
    local expected = prefix .. tostring(it.skuId)
    if not string.find(KEYS[i], expected, 1, true) then
        return cjson.encode({
            code = 2, err = 'KEYS_ORDER_MISMATCH', i = i, expected = expected, got = KEYS[i], reservationId = reservationId
        })
    end
end

-- 第一遍: 预检查 (All-or-Nothing)
local before = {}
for i, it in ipairs(items) do
    local avail = tonumber(redis.call('GET', KEYS[i]) or '0')
    local need = tonumber(it.qty)
    if avail < need then
        return cjson.encode({
            code = 1, reservationId = reservationId,
            insufficient = { skuId = tostring(it.skuId), need = need, have = avail }
        })
    end
    before[i] = { skuId = tostring(it.skuId), before = avail, qty = need }
end

-- 第二遍: 原子扣减
local resultItems = {}
for i, it in ipairs(items) do
    local after = redis.call('DECRBY', KEYS[i], tonumber(it.qty))
    resultItems[i] = { skuId = tostring(it.skuId), before = before[i].before, after = after, qty = tonumber(it.qty) }
end

local rkey = 'reservation:' .. reservationId
redis.call('HSET', rkey, 'status', 'PENDING', 'idempotentKey', idempotentKey, 'items', ARGV[4])
if expireAt and expireAt > 0 then
    redis.call('EXPIREAT', rkey, expireAt)
end

return cjson.encode({
    code = 0, reservationId = reservationId, flowId = 'F' .. reservationId, items = resultItems
})

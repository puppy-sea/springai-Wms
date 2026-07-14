-- ============================================================
-- release.lua  回加 available (幂等版, A1 修复)
-- ============================================================
-- KEYS[i]   = stock:sku:{skuId}   (复用首次 canonical 序)
-- ARGV[1]   = reservationId  (orderId, 用于幂等标记 key)
-- ARGV[2]   = itemsJson  [{"skuId":123,"qty":3}, ...]
--
-- 幂等: SETNX reservation:{reservationId}:reverted 标记。
--   已回加过 -> 跳过 INCRBY, 返回 alreadyReverted=true (防"Lua 超时但实际成功"二次回加超加)。
-- 返回 JSON:
--   {code:0, reservationId, alreadyReverted:bool, items:[{skuId,qty,after}]}
--   {code:2, err:"KEYS_ORDER_MISMATCH", ...}
-- ============================================================

local reservationId = ARGV[1]
local items = cjson.decode(ARGV[2])
local prefix = 'stock:sku:'
local revertedKey = 'reservation:' .. reservationId .. ':reverted'

-- 幂等: 已回加过则直接返回, 不再 INCRBY
if redis.call('EXISTS', revertedKey) == 1 then
    return cjson.encode({
        code = 0,
        reservationId = reservationId,
        alreadyReverted = true,
        items = {}
    })
end

local resultItems = {}
for i, it in ipairs(items) do
    local expected = prefix .. tostring(it.skuId)
    if not string.find(KEYS[i], expected, 1, true) then
        return cjson.encode({
            code = 2,
            err = 'KEYS_ORDER_MISMATCH',
            i = i,
            expected = expected,
            got = KEYS[i]
        })
    end
    local after = redis.call('INCRBY', KEYS[i], tonumber(it.qty))
    resultItems[i] = {
        skuId = tostring(it.skuId),
        qty = tonumber(it.qty),
        after = after
    }
end

-- 标记已回加 (24h TTL, 防止标记永久残留)
redis.call('SET', revertedKey, '1', 'EX', 86400)
redis.call('HSET', 'reservation:' .. reservationId, 'status', 'RELEASED')
return cjson.encode({
    code = 0,
    reservationId = reservationId,
    alreadyReverted = false,
    items = resultItems
})

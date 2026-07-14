-- inbound.lua: 入库增加 available (原子 INCRBY)
-- KEYS[i] = stock:sku:{skuId}
-- ARGV[1] = orderId
-- ARGV[2] = itemsJson [{"skuId":123,"qty":5}]
-- 返回: {code:0, orderId, items:[{skuId,before,after,qty}]}
local orderId = ARGV[1]
local items = cjson.decode(ARGV[2])
local prefix = 'stock:sku:'
local result = {}

for i, it in ipairs(items) do
    local key = prefix .. tostring(it.skuId)
    if not string.find(KEYS[i], key, 1, true) then
        return cjson.encode({code=2, err='KEYS_ORDER_MISMATCH', i=i, expected=key, got=KEYS[i]})
    end
    local before = tonumber(redis.call('GET', key) or '0')
    local after = redis.call('INCRBY', key, tonumber(it.qty))
    result[i] = {skuId = tostring(it.skuId), before = before, after = after, qty = tonumber(it.qty)}
end

return cjson.encode({code = 0, orderId = orderId, items = result})

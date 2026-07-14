# 卡片 9：Redis-DB 脑裂 → 超卖/空卖防御

> WMS-AI 学习文档 · 卡片 9
> 路径：study/card-09-redis-db-split-brain.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

200 个用户同时抢 100 件货。传统方案用数据库行锁（`SELECT ... FOR UPDATE`）——一个一个排队扣，200 个用户排队等，系统卡死。

改用 Redis 扣减（快）→ 但 Redis 和数据库可能不一致：
- **超卖**：Redis 说"有货"实际数据库已扣光（Redis 比数据库多）
- **空卖**：Redis 说"没货"实际数据库还有（Redis 比数据库少，少卖了）

### 我们的解法

**三层防御**：

1. **Lua 原子扣减 + All-or-Nothing**：200 个请求同时来，Redis Lua 脚本保证"检查够不够 + 扣减"一步完成，恰好 100 个成功、100 个失败
2. **Lua SETNX 幂等**：释放回加用 SETNX 标记，"超时但实际成功"的重试不会二次回加
3. **对账 Job 兜底**：即使 Redis 和数据库不一致，60 秒一次的 Job 自动校正

**8 轮 Codex 红军审查 + 200 并发压测验证 0 超卖。**

---

## 二、专业解析

### 2.1 架构决策

```
决策 1-A：核心出库扣减全面转向 Redisson + Redis Lua 原子预占，
         wms_stock_reservation / wms_inventory_flow 异步落库 + 对账，
         牺牲 DB 层强一致换极高吞吐。
否决项 1-B：死守 wms_inventory 行锁强一致 + 峰值限流。
理由：四张一致性表已建模，回退行锁将使这些表形同虚设；行锁在峰值下排队/死锁是已知瓶颈。
```

**专业解读**：
- 1-A（选）：Redis 扣减（快）+ DB 异步落库 + 对账兜底 = 最终一致
- 1-B（否决）：DB 行锁（准）+ 限流 = 强一致但慢
- 选择 1-A 的核心：WMS 是高并发场景，行锁排队/死锁不可接受

### 2.2 关键技术

| 技术 | 作用 | 宪法 |
|:-:|:-:|:-:|
| Lua 脚本 | 原子扣减（检查+扣减一步完成） | C1 |
| SETNX 幂等标记 | 防回加重复执行 | R1 |
| owner key fencing | 防接管后旧实例双扣 | A3 |
| CAS 乐观锁 | 防状态踩踏（PENDING→CONFIRMED/RELEASED） | C1 |
| 幂等 UNIQUE | 防重复请求 | C5 |
| 对账 Job | Redis/DB 不一致自动校正 | C4 |

---

## 三、代码实现 + 逐行解析

### 3.1 reserve.lua（Lua 原子扣减 + All-or-Nothing + fencing）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/resources/lua/reserve.lua`

```lua
-- KEYS[i]   = stock:sku:{skuId}        -- Redis 库存 key
-- ARGV[1]   = reservationId            -- 预占单号
-- ARGV[2]   = idempotentKey             -- 幂等键
-- ARGV[3]   = expireAt                  -- 预占过期时间
-- ARGV[4]   = itemsJson                 -- [{skuId:123, qty:3}, ...]
-- ARGV[5]   = ownerToken                -- A3 fencing: 当前实例 owner

-- 第 1 步: A3 硬 fencing — 校验当前实例仍是 owner（check + 扣减同 Lua 原子，消除 TOCTOU）
if ownerToken and ownerToken ~= '' then
    local ownerKey = 'idem:' .. idempotentKey .. ':owner'
    local currentOwner = redis.call('GET', ownerKey)
    if currentOwner ~= ownerToken then
        return cjson.encode({code = 3, err = 'FENCING_FAILED'})  -- 被接管，拒绝
    end
end

-- 第 2 步: R3 KEYS 防御校验 — KEYS[i] 必须包含 stock:sku:{skuId}
for i, it in ipairs(items) do
    local expected = prefix .. tostring(it.skuId)
    if not string.find(KEYS[i], expected, 1, true) then
        return cjson.encode({code = 2, err = 'KEYS_ORDER_MISMATCH'})
    end
end

-- 第 3 步: All-or-Nothing 第一遍 — 预检查，不修改任何 key
local before = {}
for i, it in ipairs(items) do
    local avail = tonumber(redis.call('GET', KEYS[i]) or '0')
    local need = tonumber(it.qty)
    if avail < need then
        return cjson.encode({code = 1, insufficient = {skuId=it.skuId, need=need, have=avail}})
    end
    before[i] = {skuId = tostring(it.skuId), before = avail, qty = need}
end

-- 第 4 步: All-or-Nothing 第二遍 — 原子扣减
local resultItems = {}
for i, it in ipairs(items) do
    local after = redis.call('DECRBY', KEYS[i], tonumber(it.qty))
    resultItems[i] = {skuId = tostring(it.skuId), before = before[i].before, after = after, qty = tonumber(it.qty)}
end

-- 写 reservation 缓存
redis.call('HSET', rkey, 'status', 'PENDING', ...)
return cjson.encode({code = 0, items = resultItems})
```

**白话文**：
1. **fencing 校验**："我还是当前 owner 吗？"——查 Redis owner key，不匹配说明被接管了，拒绝扣减（防双扣）
2. **KEYS 校验**："传进来的 KEYS 和 items 对得上吗？"——防调用方传错顺序（silent corruption）
3. **第一遍预检**：每个 SKU 够不够？任何一个不够，全部不扣（All-or-Nothing）
4. **第二遍扣减**：全部够才扣，原子执行

**专业解读**：
- **为什么用 Lua**：Java 里"检查+扣减"是两步，中间可能被其他线程插队。Lua 脚本在 Redis 里一步执行完，不会被打断。
- **All-or-Nothing 两遍循环**：第一遍只读不写（预检），第二遍才写。如果第一遍发现不足，第二遍不执行——整个脚本不会扣任何 SKU 的库存。
- **fencing 在 Lua 内**：Codex v2 发现 Java 层 verifyOwnership 和 Lua 之间有 TOCTOU 窗口 → 把 fencing 移进 Lua，check + 扣减在同一原子内。

### 3.2 release.lua（SETNX 幂等回加）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/resources/lua/release.lua`

```lua
-- 幂等: SETNX reservation:{reservationId}:reverted 标记
local revertedKey = 'reservation:' .. reservationId .. ':reverted'
if redis.call('EXISTS', revertedKey) == 1 then
    -- 已回加过 → 跳过，不再 INCRBY（防"超时但实际成功"二次回加超加）
    return cjson.encode({code = 0, alreadyReverted = true, items = {}})
end

-- 回加
for i, it in ipairs(items) do
    local after = redis.call('INCRBY', KEYS[i], tonumber(it.qty))
    resultItems[i] = {skuId = tostring(it.skuId), qty = tonumber(it.qty), after = after}
end

-- 标记已回加 (24h TTL)
redis.call('SET', revertedKey, '1', 'EX', 86400)
```

**白话文**：
- 回加前先检查"这个预占单回加过没有？"（SETNX 标记）
- 回加过 → 跳过（防止补偿 Job 重试或"超时但实际成功"导致二次回加 → 库存多算）
- 没回加过 → INCRBY 回加 + 打标记

**专业解读**（A1 修复）：
- Codex v1 发现：release 的 Lua 回加失败后，catch 把 revert_applied 回退为 0 → 重试 → 再次 INCRBY → 超加
- 修复：Lua 内 SETNX 标记 → 即使重试也不会二次 INCRBY
- SETNX 的原子性：`EXISTS` + `INCRBY` + `SET` 在同一 Lua 内原子完成

### 3.3 CAS 状态机（防踩踏）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsStockReservationMapper.xml`

```sql
-- 行级 CAS
UPDATE wms_stock_reservation
SET reservation_status = #{toStatus},
    version = version + 1,
    last_op = #{lastOp}
WHERE id = #{id}
  AND reservation_status = #{fromStatus}   -- CAS: 只允许从指定状态迁移
  AND version = #{version}                 -- CAS: version 必须匹配
  AND deleted = 0
```

**白话文**：更新预占状态时加两个条件——"当前状态必须是 X"和"version 必须是读时的值"。如果别人已经改过，affected=0，这次更新放弃。

**专业解读**：
- **双层 CAS**：`reservation_status` + `version`，双重防踩踏
- XML 手写 SQL（不用 MyBatis-Plus 自动生成的）——因为 CAS 条件复杂
- `deleted = 0` 手写——XML 不会被 MyBatis-Plus 自动加逻辑删除条件

### 3.4 压测验证

**文件位置**：`script/loadtest/loadtest.py`

```python
# 200 线程并发预占同一 SKU（库存=100，每单扣 1）
def reserve(order_id, order_no, item_id, idx):
    body = json.dumps({
        'orderId': order_id,
        'orderNo': order_no,
        'warehouseId': 1,
        'ownerId': 1,
        'businessNo': f'LOADTEST-B{idx}',
        'expireSeconds': 1800,
        'lines': [{'orderItemId': item_id, 'productId': 1, 'skuId': SKU_ID, 'goodsStatus': 'GOOD', 'qty': 1}],
    })
    # 200 线程同时发
```

**结果**：
```
成功(200):     100    ← 恰好 100 个成功（库存=100）
库存不足(40001): 100    ← 100 个被 All-or-Nothing 拒绝
其他:          0
Redis stock:sku:1 = 0  ← 100 - 100 = 0，不超卖
✅ 防超卖验证通过
```

---

## 四、Codex 审查历程（8 轮）

| 轮次 | 致命发现 | 修复 |
|---|---|---|
| v1 | 补偿 Lua 超时但成功 → 二次回加超加 | release.lua SETNX 幂等 |
| v1 | flow after=0 → 对账砍到 0 空卖 | flow writer 写真实值 |
| v1 | 接管旧实例仍执行 → 双扣 | verifyOwnership + heartbeat |
| v2 | verifyOwnership 与 Lua 间有 TOCTOU | fencing 移进 Lua（原子 check+扣减） |
| v2 | 对账过时 flow 砍合法回加 | quiet-guard（60 秒阈值） |
| v3 | heartbeat 失败抛异常 → Redis 已扣无回滚 | heartbeat 改 best-effort（try-catch 不抛） |
| v4 | release 崩溃后幂等不闭环 | status=6 时 markSuccess 收口 |
| v5 | 终扫无逃逸路径 | **通过** |

---

## 五、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| C1 禁行锁扣减 | Lua 原子扣减，不用 `FOR UPDATE` |
| C2 禁大事务 | Lua 在 `@Transactional` 外，DB 落库用 TransactionTemplate |
| C3 flow 不可变 | flow 单向追加 |
| C4 对账真源 | flow 为真源，Redis 是被校正方 |
| C5 幂等 | 幂等键 + SETNX + CAS |
| A1 AI 旁路 | 对账异常调 AI 诊断，失败不阻塞 |

---

## 六、如何验证

```bash
# 200 并发压测
python script/loadtest/loadtest.py
# 输出: 100 成功 + 100 STOCK_INSUFFICIENT + Redis=0 + 0 超卖
```

---

## 七、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| reserve.lua | `ruoyi-wms/src/main/resources/lua/` | 预占（fencing + All-or-Nothing + KEYS 校验） |
| release.lua | `ruoyi-wms/src/main/resources/lua/` | 释放回加（SETNX 幂等） |
| InventoryLuaExecutor.java | `ruoyi-wms/src/main/java/org/dromara/wms/redis/` | Redisson 封装（EVALSHA + 回退 EVAL） |
| InventoryReservationServiceImpl.java | `ruoyi-wms/src/main/java/org/dromara/wms/service/impl/` | reserve/confirm/release 业务编排 |
| WmsStockReservationMapper.xml | `ruoyi-wms/src/main/resources/mapper/wms/` | CAS UPDATE SQL |
| IdempotentServiceImpl.java | `ruoyi-wms/src/main/java/org/dromara/wms/service/impl/` | 幂等（UNIQUE + 双检 + 接管） |
| loadtest.py | `script/loadtest/` | 200 并发压测脚本 |

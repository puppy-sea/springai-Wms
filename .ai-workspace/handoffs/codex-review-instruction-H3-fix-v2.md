# Codex v3 复审指令：T1-2 模块 1 H3-fix-v2（残留项硬修复核）

> 致 Codex（红军复审官）｜日期：2026-07-09
> v2 结论：有条件通过（A2/A3 仍致命，A4 仍高危）
> v2 回应：已追加在原报告末尾「蓝军修订回应 v2」节
> 本次：**复核 A3（Lua 硬 fencing）/ A2（quiet-guard）/ A4（诚实状态）是否真闭环，查新引入缺陷。**

## 1. 三条残留修复（逐条验真伪）

### A3（Codex「必须 fencing 进 Lua」—— 重点项目）
蓝军修法：
- `IdempotentService.tryAcquire/heartbeat` 在 Redis 写 `idem:{key}:owner` = ownerInstance（TTL 60s）。
- `reserve.lua` 加 `ownerToken` ARGV，DECRBY 前 `GET idem:{key}:owner == ownerToken`，不等返 `code=3 FENCING_FAILED`。
- check + DECRBY 同 Lua 原子。

**你要验**：
1. **TOCTOU 是否真消除**：fencing check 与 DECRBY 在同一 Lua 脚本，理论上原子。确认 Lua 内不存在"check 后、DECRBY 前可被中断"的路径。
2. **DB claim 与 Redis owner key 非原子**：tryAcquire 先 DB insert 后 Redis set。若 DB 成功但 Redis set 失败（Redis 抖动），记录留 PROCESSING 但无 owner key → 后续 reserve Lua fencing 必失败（GET=nil≠token）。判定：是否需把 Redis owner key 写入与 DB claim 做成"DB 成功则 Redis 必须成功"（如重试 setOwnerRedis），还是靠 60s 超时接管自愈可接受？
3. **owner key TTL 60s 与长操作**：若单次 reserve（heartbeat + Lua + DB 落库）> 60s，owner key 过期。同一实例若被调用方超时重试（同 businessNo）→ tryAcquire PROCESSING 过期 → 自接管 → 新 owner key → Lua fencing 通过 → **二次 DECRBY 双扣**？判定此窗口是否仍致命，TTL 是否应≥业务最大执行时间。
4. **takeover 覆盖 owner key 的原子性**：casTakeover（DB）成功后 setOwnerRedis（Redis）。若 DB takeover 成功但 Redis set 失败 → 新 owner 无 Redis key → 新 owner 的 Lua fencing 失败。同 #2。

### A2（quiet-guard）
蓝军修法：`ReconcileJob` auto-down 仅对 quiet SKU（latest flow.create_time ≤ now-60s）；active 只检测。

**你要验**：
1. quiet 阈值 60s 是否覆盖跨订单竞态窗口（两单同 SKU 交错 < 60s → 都 active → skip；> 60s 无操作 → quiet → 安全下校）。
2. **热 SKU 永不自愈**：持续有 flow 的 SKU（>1 次/60s）永远 active → 过时 over-count 永不自动修。判定可接受（A1 已堵 over-count 源）还是需补"热 SKU 也校正"的安全路径。
3. flow.create_time 由 MetaObjectHandler 填充，quiet 判定是否可信（有无 create_time 为 null 的 flow 漏网）。

### A4（诚实状态）
蓝军修法：release status=6 → SELECT reservations → 全 RELEASED 才 markSuccess（revertDeferred=any revert_applied=0）；不一致抛 UNKNOWN。

**你要验**：
1. status=6 + 全 RELEASED + revert_applied=0（回加补偿中）→ 返回成功 + revertDeferred=true。调用方据此不重试 release。补偿 Job 是否会闭环把 revert_applied 置 1？闭环后重放返回 revertDeferred=false？验证链路。
2. status=6 + 有非 RELEASED reservation → UNKNOWN。系统如何从此态恢复？是否有人工/Job 修复路径，还是永久卡死？

## 2. 回归检查（新引入缺陷）

- `reserve.lua` 加 fencing 后，正常路径（owner key 存在 + token 匹配）是否仍正确扣减。
- `IdempotentServiceImpl` 注入 RedissonClient 后，markSuccess/markFail 的 deleteOwnerRedis 是否影响正常流程。
- 对账 quiet-guard 是否误把"刚完成的合法操作"当 active 跳过（导致该修的不修）。
- wms pom 显式声明 compiler plugin + lombok（是否影响其他模块或打包）。

## 3. 输出要求

1. 在原报告末尾追加「**复审结论 v3**」节。
2. 结论：`通过` / `有条件通过（列残留）` / `驳回`。
3. A3/A2/A4 逐条 `已闭环`/`残留(等级+修复)`/`新缺陷`。
4. 重点给 A3 #2/#3（DB-Redis 非原子 + TTL 过期双扣）明确判定。
5. 只审不改。

## 4. 约束

- 以本地代码为准（`RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`），重点读 `reserve.lua`、`IdempotentServiceImpl`、`InventoryReservationServiceImpl.reserve/release`、`ReconcileJob`。
- 验真伪看代码逻辑 + 测试覆盖，不接受"测试绿即安全"。
- A3 是你最看重项，请明确判定"TOCTOU 是否真消除"+"DB-Redis 非原子是否仍致命"。

# Codex 复审指令：T1-2-H4（force-reconcile / R4 脑裂保护 / R6 差异单）

> 致 Codex（红军复审官）｜日期：2026-07-10
> 审查对象：H4 新增代码（在 H1+H2+H3 基础上，v5 终审通过的模块 1 上补完）
> 代码位置：`RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`
> 上游基准：T0-2 v2.0 设计 §6(R4) §7(R6) + Codex v5 终审残留清单

## 0. 背景

v5 终审通过后，蓝军补完 H4：force-reconcile 管理端点、R4 脑裂保护模式（手动开关）、R6 确认后缺货差异单流转。40 测试全绿（无回归）。请审查 H4 新增代码是否引入新逃逸路径。

## 1. 三项新增（逐条验）

### ① Force-Reconcile 端点
**代码**：`WmsReconcileController.force()` — 取 flow 最新 after_available 为 expected，**跳过 quiet-guard**，直接 SET Redis=expected + CAS 更新 wms_inventory。

**你验**：
1. 强制校正是否有"管理员校正了过时 flow 值 → 把合法库存砍掉"风险？这是手动操作，是否需要二次确认？
2. CAS 更新 wms_inventory（读 version → update with version）是否有 TOCTOU？
3. 是否存在"并发 force 同 SKU"导致互相覆盖？

### ② R4 脑裂保护模式
**代码**：`InventoryProtectiveMode`（Redis 标记 + 1h TTL）+ `InventoryLuaExecutor.executeReserve` 前置 `if (protectiveMode != null && protectiveMode.isEnabled())` → 抛 `PROTECTIVE_MODE_ON`。

**你验**：
1. 保护模式开启后，**已在执行中的 reserve**（Lua 已跑但 DB 未落）是否受影响？（应不受影响，只拦新请求）
2. `protectiveMode` 为 null（Spring 注入失败/测试环境）时跳过检查——是否有"保护模式被绕过"风险？
3. 保护模式标记存 Redis（用 `RedisUtils`）——如果 Redis 本身就是脑裂源，标记读写可能不一致。是否可接受（Redis 全挂 = 系统级故障）？
4. 1h 自动过期——是否够长？管理员忘了关 vs 永远关着？

### ③ R6 差异单流转
**代码**：`WmsDiffOrderServiceImpl` — `reportShortPick`（建差异单，reservation 不改）→ `processLoss`（反向 flow：total减，available 不变，before=after=当前值）/ `processRestock`（补货 flow：available += 缺口）。

**你验**：
1. **loss flow 的 available before/after 是否正确**（=当前值，不是 0）？v1 的 A2 教训——flow after=0 会让对账砍到 0。已修，请确认。
2. **restock flow 的 available before/after**（before=当前 DB available, after=当前+缺口）是否与对账兼容？restock 写的是 DB available（不写 Redis），对账以 flow 为真源 → 对账会不会据此校正 Redis？
3. **差异单状态机 CAS**（0→1/2→3/4）是否有部分成功窗口？
4. **@Transactional 包 flow insert + diff update**——是否违反 C2（禁大事务包 Redis/MQ）？此处只包 DB 操作（flow insert + diff CAS），不涉及 Redis/MQ，合规。请确认。
5. **restock 补货不回 Redis**——available 只加在 flow，不加在 Redis stock:sku:X。这是否意味着 Redis available < 实际（对账会 under-count → 只告警不上调）？是否需要同步 Redis？

## 2. 回归检查

- H4 新增的 `InventoryProtectiveMode` 注入到 `InventoryLuaExecutor` 构造器——是否影响 H1-H3 的 reserve/release/补偿链路？
- `WmsReconcileController` 用 `RedissonClient` 直接操作 Redis——是否绕过了 `InventoryLuaExecutor` 的封装？是否可接受（管理端点非热路径）？
- `WmsDiffOrderServiceImpl` 用 `@Transactional`——是否与宪法 C2 兼容（只包 DB，不包 Redis）？

## 3. 输出要求

1. 在 `.ai-workspace/designs/T1-2-H4-review.md` 写审查报告。
2. 结论：`通过` / `有条件通过` / `驳回`。
3. 三项逐条 `已闭环`/`残留(等级+修复)`/`新缺陷`。
4. 全局扫：H4 是否引入新的超卖/空卖/双扣逃逸路径。
5. 只审不改。

## 4. 约束

- 以本地代码为准。
- H1-H3 已 v5 终审通过，本轮只审 H4 新增（`WmsReconcileController` / `WmsProtectiveModeController` / `InventoryProtectiveMode` / `WmsDiffOrderServiceImpl` / `WmsDiffOrderController`）。
- R6 restock 补货不回 Redis 是有意设计（补货是 DB 层调整，Redis available 由对账 Job 从 flow 同步）——请判定此设计是否合理而非直接要求改。

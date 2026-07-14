# Codex 红军审查指令：T1-2 模块 1（H1+H2+H3）并发/脑裂攻击复审

> 致 Codex（红军审查官）
> 来源：CLAUDE.md「让 Codex 回收 review」+ AGENTS.md「代码审核：是否偏离设计/CRUD化/违反一致性与容错」
> 日期：2026-07-09
> 审查对象：WMS-AI 模块 1 核心交易与并发控制（出库预占/确认/释放 + 补偿/对账/自愈闭环）

---

## 0. 你的角色与任务

你是红军。蓝军（Claude Code）已按 T0-2 模块 1 v2.0 设计 + T0-1 架构宪法，完成了 H1（基座）/H2（reserve/confirm/release 业务）/H3（补偿/对账/自愈 Job）三批实现，并自测 35 个单测全绿。

你的任务：**以并发/脑裂/超卖为视角，攻击以下代码，找出 v2.0 设计未覆盖或实现偏离设计的致命/高危缺陷。只审不改代码。**

---

## 1. 审查范围（文件清单）

后端模块根：`d:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`

### H1 基座
- `common/exception/ReservationErrorCode.java` / `WmsExceptions.java`
- `common/domain/WmsBaseEntity.java` / `common/utils/InventoryKeys.java` / `common/utils/LogKv.java`
- `redis/InventoryLuaExecutor.java` + `resources/lua/reserve.lua` + `resources/lua/release.lua`
- `domain/` 8 实体（WmsStockReservation/WmsOutboundOrder/WmsOutboundOrderItem/WmsInventory/WmsInventoryFlow/WmsIdempotentLog/WmsInventoryCompensate/WmsDiffOrder）
- `mapper/` 8 Mapper + `resources/mapper/wms/` 5 XML（含 CAS UPDATE）
- `service/IdempotentService` + `impl/IdempotentServiceImpl`

### H2 业务
- `service/InventoryReservationService` + `impl/InventoryReservationServiceImpl`（reserve/confirm/release）
- `controller/InventoryReservationController`
- `domain/bo/` `domain/vo/`（请求/响应 DTO）

### H3 闭环
- `config/WmsScheduleConfig.java`
- `job/CompensateJob.java` / `job/TtlReleaseJob.java` / `job/ReconcileJob.java` / `job/IdempotentCleanupJob.java`

### 上游参考（对照审查基准）
- 设计：`.ai-workspace/designs/T0-2-module1-core-transaction.md`（v2.0，含 §2 预占时序/§3 TTLvs确认/§4 Lua契约/§5 接口异常码/§6 R4脑裂/§7 红军审查请求）
- 宪法：`.ai-workspace/specs/T0-1-project-boundary.md`（v2，12 条铁律 C1-C6/A1-A3/F1-F2/O1）
- DDL：`RuoYi-Vue-Plus-5.X/script/sql/wms.sql` + `wms_v2_patch_idempotent.sql`
- 配置：`ruoyi-admin/src/main/resources/application.yml`（tenant.excludes 16 表）

---

## 2. 攻击清单（重点打这些，按优先级）

### P0 致命（必须给出判定）

**A1. R1 补偿的"Lua 超时但实际成功"超加窗口**
- 代码：`CompensateJob.process` → CAS `casMarkRevertApplied` 0→1 → `luaExecutor.executeRelease` → 失败 catch 回退 `revert_applied=0`。
- 攻击：若 Lua 脚本实际执行了 `INCRBY`（回加成功）但客户端读响应超时→ catch 触发→回退 revert_applied=0→ 下次重试 CAS 0→1 再次成功→ 再次 INCRBY→ **库存超加（空卖反向：Redis 多于实际）**。
- 判定：对账 Job（ReconcileJob over-count 向下校正）能否在下次扫描周期内兜住？兜住前是否已造成下游基于错误 available 接单？给出修复建议（如 Lua 幂等化 / 回加前先读 revert_applied 二次确认 / fencing）。

**A2. 对账基于过时 flow 真值砍掉合法回加（空卖）**
- 代码：`ReconcileJob.run` → `selectLatestPerSku(since)` 取 flow `after_available` 为 expected → 若 Redis > expected 则向下校正。
- 攻击：时序——（1）reserve 扣 Redis 100→97，flow 已写 97；（2）release 回加 97→100，但 release 的 flow **还未提交**（异步/事务中）；（3）对账此刻读到最新 flow=97（reserve 的），Redis=100 → 判 over-count → set Redis=97 → **砍掉了合法的回加 3 件 → 空卖**。
- 判定：对账的 expected 时效性是否会被"已完成 Redis 操作但 flow 未落"的窗口污染？这是否违背 C4"flow 为真源"的前提（flow 必须先于或同于 Redis 状态变更）？给修复建议。

**A3. R2 接管"旧实例仍活着"导致双扣**
- 代码：`IdempotentServiceImpl.tryAcquire` → 旧 PROCESSING 超时 → `casTakeover` 抢占 → 新实例继续执行业务（含 Lua 扣减）。
- 攻击：旧实例可能并未崩溃，只是心跳过期（GC、网络抖动）→ 旧实例仍在执行 Lua 扣减 → 新实例接管后也执行 Lua → **同一 idempotent 键双扣**。
- 判定：R2 接管缺少"旧实例真停止"的保证。给修复建议（如 fencing token / 旧实例执行前检查 owner / 接管后强制旧 Lua 失败）。

**A4. release 路径崩溃恢复链的孤儿事件**
- 代码：`InventoryReservationServiceImpl.release` → 订单 CAS 2→6 → 批量 reservation 1→4 → Lua 回加失败写 `RELEASE_REVERT_PENDING` 事件 → `markSuccess` → 返回。
- 攻击：若"写事件后、markSuccess 前"崩溃 → idempotent 留 PROCESSING → 重试 release → 订单 CAS 2→6 affected=0 → 抛 `ORDER_ALREADY_RELEASED` → idempotent 仍不 markSuccess → 留 PROCESSING 孤儿。但补偿事件已写、reservation 已 RELEASED(revert_applied=0)。
- 判定：补偿 Job 能否正确处理这条孤儿事件（reservation 已 RELEASED 但 revert_applied=0）？会不会无限重试？PROCESSING 孤儿靠 IdempotentCleanupJob 标 FAIL，但事件 status=0 会被 CompensateJob 反复扫——CAS revert_applied 守门是否真能终止？验证。

**A5. confirm vs TTL-release 的 tryAcquire 副作用泄漏**
- 代码：`TtlReleaseJob` 调 `release(orderId, "TTL-cycle", "TIMEOUT")`；release 内 `tryAcquire` 先 INSERT PROCESSING 再做订单 CAS。若 CAS affected=0（被 confirm 抢先）→ 抛 `ORDER_ALREADY_CONFIRMED` → idempotent 留 PROCESSING（未 markSuccess）。
- 攻击：每次 TTL 扫到已确认单都留一条 PROCESSING 孤儿 + 一条 flow?（release 在 CAS 前不写 flow，CAS 失败即抛，无 flow）。PROCESSING 孤儿靠 CleanupJob 清。但高频 TTL 扫已确认单会堆积 PROCESSING。
- 判定：可接受还是需在 release 入口先 SELECT order 状态避免无谓 tryAcquire？给建议。

### P1 高危

**B1. release reconstructCanonical 与 reserve 的 canonical 一致性**
- reserve 用 `InventoryKeys.build`（按 skuId 排序+聚合）生成 KEYS；release 从 reservation 行 `reconstructCanonical`（同样排序+聚合 reservedQty）。
- 攻击：若 reservation 的 `reserved_qty` 被任何路径修改（不应修改但审查），release 回加量与原扣减不符。审查 `reserved_qty` 的不可变性（是否有 update 路径）。

**B2. 对账 wms_inventory 更新无 CAS version**
- `ReconcileJob.syncInventory` 用 LambdaUpdate set available=expected where 复合键，无 version 条件。
- 攻击：单节点 MVP 无并发；但多实例对账会互相覆盖。审查是否需加 version CAS 或限定单实例。

**B3. CompensateJob 事件 status 流转无 CAS（多实例）**
- fetch status=0 → 处理 → update status=1，无 CAS on event status。
- 攻击：多实例并发 fetch 同事件 → 都处理 → revert_applied CAS 守门防双 Lua，但 event 会被双 update（幂等 set）。审查多实例语义，确认 revert_applied CAS 足够。

**B4. flow before/after total/locked/frozen 置 0**
- H2 reserve/confirm/release 写 flow 时 total/locked/frozen 维度置 0（只保 available）。
- 攻击：对账只同步 available；wms_inventory.total/locked/frozen 永远不同步 → 盘亏/出库消耗账实不准。审查 MVP 是否可接受，还是必须在 H4 补全 flow 真值。

**B5. tenant.excludes 完整性**
- 审查 `application.yml` 的 tenant.excludes 是否覆盖全部 16 张 wms 表（含 wms_inventory_compensate/wms_diff_order）。遗漏会导致租户插件给 wms 表拼 tenant_id 条件 → 查不到数据。

### P2 二期（记录即可）

- TTL 仅扫表兜底，无 keyspace 通知（实时性差）。
- 对账 total/locked/frozen 维度未同步。
- @Scheduled 单节点，未用 SnailJob（分布式调度）。
- R4 脑裂保护模式未实现（v2.0 §6 留 H4）。
- R6 reportShortPick/batchRelease 未实现（接口抛 UnsupportedOperationException）。

---

## 3. 宪法合规检查（逐条判定违反/合规）

对照 `T0-1-project-boundary.md` v2 第 4 节 12 条铁律，逐条检查 H1+H2+H3 实现：

- **C1** 禁行锁扣减 → 是否有用 `@Transactional`+`SELECT FOR UPDATE` 锁 `wms_inventory`？
- **C2** 禁大事务包 MQ/Redis → Lua 调用是否在 `@Transactional`/`TransactionTemplate` 之外？
- **C3** flow 不可变 → 是否只有 insert 无 update/delete？
- **C4** 对账真源 → 对账是否以 flow 为准（而非 Redis/ES）？
- **C5** 幂等 → 复合键 + UNIQUE + 双检是否到位？
- **C6** ES 不持真值 → 本模块是否引入 ES？（应未引入）
- **A1** AI 旁路 → 本模块是否无 AI？（应无）
- **A2** 波次 AI 影子模式 → 不涉及本模块。
- **F1** R<T>/ServiceException → 异常是否统一走 ServiceException？
- **F2** Redisson → 是否用 RedissonClient 而非 RedisTemplate？
- **O1** 埋点+告警 → 关键节点（CAS 冲突/补偿失败/对账差异/超卖）是否有 log + 告警？

---

## 4. 输出要求

1. **审查报告**写入：`.ai-workspace/designs/T1-2-module1-core-transaction-review-H1H2H3.md`
2. **结论**：`通过` / `有条件通过（列修改项）` / `驳回（列致命项）`
3. **发现清单**：每条含——编号 / 等级(P0/P1/P2) / 攻击点 / 触发场景（具体输入+状态）/ 影响 / 代码位置(file:line) / 修复建议。
4. **宪法合规表**：12 条逐行 合规/违反(+具体)。
5. **不要改代码**——只输出审查报告。蓝军据你报告出 v2 修订。

---

## 5. 约束

- 以本地代码为准，不臆测未读的文件。
- 攻击点必须有具体触发场景（输入+状态→错误结果），不接受"可能有问题"式空泛结论。
- 若某攻击点经审查确认安全，明确标注"安全，理由：…"，不要留模糊。
- 重点关注 H3（补偿/对账）的时序与崩溃恢复——这是 H1/H2 自测无法覆盖的盲区。

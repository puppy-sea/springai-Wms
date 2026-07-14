# Handoff T1-2-H4：补完未覆盖项（force-reconcile / R4 脑裂保护 / R6 差异单 / SnailJob 迁移）

> 阶段：T1-2 第 4 个 handoff（模块 1 收尾）
> 上游：T0-2 v2.0 设计 §6(R4) §7(R6) §9(H3 防雪崩) + Codex v5 终审残留清单
> 基座：H1+H2+H3 已完成，40 测试绿，200 并发压测通过
> 状态：**待执行**

---

## 0. 一句话目标

补完 Codex v5 终审残留 + 设计文档留的未覆盖项：**force-reconcile 管理端点**、**R4 脑裂保护模式**、**R6 确认后缺货差异单流转**、**@Scheduled → SnailJob 迁移评估**。不引入 MQ amqp（用 DB 补偿事件 + SnailJob 替代，除非你明确要上 RabbitMQ）。

---

## 1. MUST DO

### 1.1 Force-Reconcile 管理端点（热 SKU over-count 人工修复路径）

Codex v3 残留 #4：热 SKU（持续有 flow）永远 active → over-count 只告警不自修。需补人工触发端点。

- `POST /wms/reconcile/force` — 管理员手动触发对某 SKU 强制对账（跳过 quiet-guard）。
- 参数：`skuId`（必填）、`warehouseId`、`ownerId`、`goodsStatus`（可选，缩小范围）。
- 逻辑：取 flow 最新 after_available 为 expected → 如果 Redis > expected → 直接 SET Redis=expected + syncInventory CAS + 写对账 flow（**跳过 active 判定**）→ 返回校正前后差异。
- 权限：`@SaCheckPermission("wms:reconcile:force")` 或至少 `@SaCheckLogin`。
- 安全：一次只对一个 SKU（不批量），管理员操作需谨慎。

### 1.2 R4 脑裂保护模式（Redis 主从切换保护）

设计 v2.0 §6：
- `InventoryProtectiveMode` — 检测 Redis 异常 → 切保护模式 → 预占限流/串行/暂停热点 SKU。
- 触发条件（任一）：Redisson 锁续约失败率 > 阈值 / Lua P99 延迟超阈值 / Redis 主从切换事件。
- 保护行为：新预占请求收到 `PROTECTIVE_MODE_ON`(40013) → 调用方重试；已进行中的预占继续完成。
- 退出条件：稳定窗口（连续 N 分钟无异常）→ 逐步恢复。
- 实现：一个 `@Component` 状态机 + `InventoryLuaExecutor.executeReserve` 前置检查 + 监控埋点。
- MVP 简化：**不做自动检测**（需要 Redis 事件监听），只做**手动开关**（管理端点 `POST /wms/protective-mode/on|off`）+ Lua 执行器前置检查开关。自动检测列 H4 后续。

### 1.3 R6 确认后缺货差异单流转

设计 v2.0 §7 + §1.3 状态机：
- `POST /wms/reservation/short-pick` — 拣货员上报缺货/破损。
- 参数：`reservationId`、`shortageQty`、`diffType`(LOSS/RESTOCK)。
- 逻辑：
  1. 建 `wms_diff_order`（SHORT_PICK_PENDING），**reservation 仍 CONFIRMED 不改**。
  2. 运营判定：
     - `POST /wms/diff/{id}/loss` — 盘亏：写反向 flow（减 total，不动 available）+ 下游撤销事件。
     - `POST /wms/diff/{id}/restock` — 补货：写补货 flow（available += 缺口）+ 下游补发事件。
  3. **绝不调 release.lua**（防二次释放）。
- 实现：`WmsDiffOrderService` + `WmsDiffOrderController`。

### 1.4 @Scheduled → SnailJob 迁移评估

- 评估 4 个 Job（CompensateJob/TtlReleaseJob/ReconcileJob/IdempotentCleanupJob）从 `@Scheduled` 迁移到 SnailJob 的可行性与成本。
- MVP：**不实际迁移**（@Scheduled 单节点够用），只在 handoff 文档里写迁移方案 + TODO。如果多节点部署，再迁移。

---

## 2. MUST NOT DO

- ❌ 不引入 `spring-boot-starter-amqp`（DB 补偿事件 + SnailJob 已够，除非你明确要上 MQ）
- ❌ 不实现 MQ 真发送
- ❌ 不实现 TTL keyspace 通知（扫表兜底够用）
- ❌ 不实现波次 AI / 归因 Agent（那是 H4-AI，不是这个 H4）
- ❌ 不在 @Transactional 包 Lua
- ❌ R6 差异单不调 release.lua

---

## 3. 交付文件清单

```
ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/
  controller/WmsReconcileController.java      (force-reconcile 端点)
  controller/WmsDiffOrderController.java       (short-pick + loss/restock)
  controller/WmsProtectiveModeController.java  (脑裂保护开关)
  service/WmsDiffOrderService.java + impl     (差异单流转)
  redis/InventoryProtectiveMode.java          (保护模式状态机)
  config/WmsScheduleConfig.java              (已有, 评估 SnailJob 迁移 TODO 注释)
ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/
  job/ForceReconcileTest.java
  service/WmsDiffOrderServiceTest.java
  redis/InventoryProtectiveModeTest.java
```

---

## 5. 验收标准（DoD）

1. `POST /wms/reconcile/force?skuId=1` 能强制校正热 SKU 的 over-count（跳过 quiet-guard）。
2. `POST /wms/protective-mode/on` 后 reserve 返回 `PROTECTIVE_MODE_ON`(40013)；`off` 后恢复。
3. `POST /wms/reservation/short-pick` 建差异单 → `POST /wms/diff/{id}/loss` 写反向 flow（total 减，available 不变）→ `POST /wms/diff/{id}/restock` 写补货 flow（available += 缺口）。
4. R6 差异单流转全程不调 release.lua。
5. 全套件回归绿（H1+H2+H3 + H4 新增测试）。
6. SnailJob 迁移方案写在 `WmsScheduleConfig` 注释 + handoff 文档。

---

## 7. 待确认

1. MQ：不引 amqp（DB 补偿事件 + SnailJob 替代）？——**默认不引**。
2. R4 脑裂保护：MVP 只做手动开关？——**默认是**（自动检测需 Redis 事件监听，列后续）。
3. SnailJob：不实际迁移，只写方案？——**默认只写方案**。

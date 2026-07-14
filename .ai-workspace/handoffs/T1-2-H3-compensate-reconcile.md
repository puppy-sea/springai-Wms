# Handoff T1-2-H3：补偿 / 对账 / 自愈闭环 Job

> 阶段：T1-2 第 3 个 handoff
> 产物类型：实现任务包（handoffs/）
> 日期：2026-07-09
> 上游：`designs/T0-2-module1-core-transaction.md` v2.0（§3 R1 / §6 R4 / §9 H3 / S10 / C4）
> 基座依赖：H1（Lua/CAS/幂等）+ H2（reserve/confirm/release）已完成并验证
> 执行者：Claude Code（实现侧）
> 状态：**待执行**

---

## 0. 一句话目标

落地 4 个后台 Job 把 H2 留的"未覆盖闭环"补上：**R1 补偿 Job**（回加失败重试）、**TTL 释放 Job**（预占超时自释放）、**对账 Job**（Redis/DB/flow 一致性校正）、**幂等孤儿清理 Job**（R2 超时 PROCESSING 兜底）。用 Spring `@Scheduled`（MVP 单节点，生产可迁 SnailJob）。

**不含** R4 脑裂保护模式 / R6 差异单 / batchRelease / MQ amqp（留 H4）。

---

## 1. MUST DO

### 1.1 调度基座
- [ ] `WmsScheduleConfig`（`@Configuration @EnableScheduling`），wms 模块内，admin 扫描加载。
- [ ] 所有 Job 用 `@Scheduled`，固定延迟 + 初始延迟，避免冷启动撞峰。

### 1.2 R1 补偿 Job（`CompensateJob`）
- 扫 `wms_inventory_compensate` 中 `compensate_status=0(待处理)` 且 `event_type=RELEASE_REVERT_PENDING` 的事件（分页 + 限速）。
- 对每条：从 payload(itemsJson) 重建 canonical keys → `InventoryLuaExecutor.executeRelease` 回加 available。
  - 成功 → `revert_applied=1`（reservation）+ 事件 `compensate_status=1(成功)`。
  - 失败 → `retry_count++`、`next_retry_at` 退避、`last_error`；达 `max_retry` → `compensate_status=3(死信)` + 告警。
- 幂等：`executeRelease` 内 Lua `INCRBY` 是幂等的吗？**不是**——重复 INCRBY 会多加。必须先查 `revert_applied`，只对 `revert_applied=0` 的执行；执行后立即 CAS `revert_applied 0→1`。**只有 CAS 成功才调 Lua**，CAS 失败说明已被其他实例处理，跳过。
- SLA 超时（`sla_deadline < now` 且仍待处理）→ 告警。

### 1.3 TTL 释放 Job（`TtlReleaseJob`，S10 扫表兜底）
- 扫 `wms_stock_reservation` 中 `reservation_status=1(PENDING)` 且 `expire_time < now`（分页，按 `idx_expire_status` 索引）。
- 对每条：调 `InventoryReservationService.release(orderId, businessNo="TTL-"+reservationId, reason="TIMEOUT")`。
  - release 内部订单级 CAS 2→6；若订单已被 confirm（affected=0）→ 返回 ALREADY_CONFIRMED（正常，跳过）。
  - 幂等：release 自带幂等键（orderId:RELEASE:TTL-xxx），重复扫到同条不二次释放。
- 限速 + 分片（按 reservation_id mod N 分批，避免雪崩，H3）。

### 1.4 对账 Job（`ReconcileJob`，C4）
- 以 `wms_inventory_flow` 为真源，按 sku 聚合**最新一条 flow 的 `after_available_qty`** = 期望 Redis available。
- 对每个有 flow 的 sku：
  - 读 Redis `stock:sku:{skuId}` 实际值。
  - 若 Redis != 期望 → 以 flow 为准校正 Redis（`SET stock:sku:{skuId} 期望值`）+ 记一条对账 flow（biz_type=ADJUST, operation_type=RELEASE/INCREASE，记录差值）+ 告警。
  - 同步 `wms_inventory.available_qty = 期望`（CAS version）。
- 范围限制：只对账"最近 N 分钟有 flow"的 sku（避免全表扫）。
- **不校正 total/locked/frozen 的复杂维度**（MVP 只保 available 一致，防超卖核心）。

### 1.5 幂等孤儿清理 Job（`IdempotentCleanupJob`，R2 兜底）
- 扫 `wms_idempotent_log` 中 `process_status=1(PROCESSING)` 且 `processing_expire_at < now - 宽限期`（如 expire 后再宽限 60s，确保真失联）。
- 对每条：CAS `process_status 1→3(FAIL)` + `result_code=TIMEOUT`（让重试请求走 PROCESSING 而非卡死；或直接接管——H1 的 tryAcquire 已能接管超时，此 Job 是双保险，把长期卡死的标记 FAIL 释放 UNIQUE 心理压力）。
- 注意：UNIQUE 约束在 idempotent_key 上，PROCESSING 记录不会占额外 UNIQUE 槽（同一 key 只一行），所以此 Job 主要为可观测性 + 防无限 PROCESSING。

### 1.6 测试（Redis+DB 真打，直接调 Job 方法不走 cron）
- `CompensateJobTest`：种 reservation(revert_applied=0) + compensate 事件 + Redis 未回加 → 调 job → assert revert_applied=1 + Redis 回加 + 事件 status=1。
- `TtlReleaseJobTest`：种 reservation(PENDING, expire_time=过去) + order(2) + Redis已扣 → 调 job → assert order 6 + reservation 4 + Redis 回加。
- `ReconcileJobTest`：种 flow(after_available=97) + Redis 故意设成 90(少) → 调 job → assert Redis 校正回 97 + wms_inventory.available=97 + 对账 flow 记录。
- `IdempotentCleanupJobTest`：种 PROCESSING + expire 过期 → 调 job → assert process_status=3(FAIL)。

---

## 2. MUST NOT DO

- ❌ 不引 spring-boot-starter-amqp / spring-ai / es / canal
- ❌ 不实现 R4 脑裂保护模式（H4）
- ❌ 不实现 R6 `reportShortPick` 差异单流转 / `batchRelease`（H4）
- ❌ 不在 `@Transactional` 包 Lua 调用
- ❌ 补偿 Job 不得重复 INCRBY（必须先 CAS `revert_applied 0→1` 才调 Lua）
- ❌ 对账 Job 不得把 ES 当真源（C6）；不得用行锁扣减 wms_inventory（C1，用 CAS version）
- ❌ 不写 SnailJob（MVP 用 @Scheduled；生产迁移留 TODO）

---

## 3. 输入与约束

- 设计：v2.0 §3(R1) / §6(R4 暂不做) / §9(H3 防雪崩) / S10(TTL) / C4(对账真源)
- 宪法：C1(禁行锁) C3(flow 不可变,对账只追加) C4(对账真源) C5(幂等) F2(Redisson) O1(埋点+告警)
- H2 已就位：InventoryReservationService.release / InventoryLuaExecutor.executeRelease / 8 实体+Mapper / wms_inventory_compensate 表

### 关键不变量
1. **补偿幂等**：CAS `revert_applied 0→1` 成功才调 Lua；CAS 失败跳过（防重复 INCRBY 超加）。
2. **TTL 释放幂等**：走 release 的幂等键 + 订单级 CAS，重复扫到同条不二次释放。
3. **对账以 flow 为真源**：Redis 被校正为 flow 的 after_available，不是反之。
4. **Job 限速**：分页 + 延迟，防雪崩（H3）。
5. **Job 失败不互相拖垮**：每个 Job 独立 try-catch，单条失败不中断整批。

---

## 4. 交付文件清单

```
ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/
  config/WmsScheduleConfig.java
  job/CompensateJob.java
  job/TtlReleaseJob.java
  job/ReconcileJob.java
  job/IdempotentCleanupJob.java
ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/job/
  CompensateJobTest.java
  TtlReleaseJobTest.java
  ReconcileJobTest.java
  IdempotentCleanupJobTest.java
```

---

## 5. 验收标准（DoD）

1. CompensateJob：回加失败事件被重试成功 → revert_applied=1 + Redis 回加 + 事件 status=1。
2. CompensateJob 幂等：同事件二次跑不重复 INCRBY（CAS 0→1 守门）。
3. CompensateJob 死信：达 max_retry 仍失败 → status=3 + 告警。
4. TtlReleaseJob：过期 PENDING 预占被释放 → order 6 + reservation 4 + Redis 回加。
5. TtlReleaseJob：已被 confirm 的过期预占 → 跳过（ALREADY_CONFIRMED 不报错）。
6. ReconcileJob：Redis 与 flow 不一致 → Redis 校正为 flow 真值 + wms_inventory.available 同步 + 对账 flow 记录。
7. IdempotentCleanupJob：超时 PROCESSING → 标记 FAIL(3)。
8. 默认 `mvn test -Plocal` 全绿（H1+H2+H3 回归，WmsHttpSmokeTest 仍 disabled）。
9. 宪法合规：无 @Transactional 包 Lua；对账不碰 ES；wms_inventory 用 CAS 不用行锁；flow 仅追加。

---

## 6. 风险与未覆盖（留 H4）

| 项 | H3 | H4 |
|---|---|---|
| R4 脑裂保护模式 | 不做 | 做 |
| R6 reportShortPick + batchRelease | 不做 | 做 |
| MQ amqp 真发送 | 不做 | 做 |
| SnailJob 迁移（分布式调度） | @Scheduled 占位 | 评估迁移 |
| TTL keyspace 通知（实时） | 只扫表兜底 | 加 keyspace 通知 |
| 对账 total/locked/frozen 维度 | 只保 available | 补全 |

---

## 7. 待执行者确认的歧义

1. 调度用 `@Scheduled`？——**默认是**（MVP 单节点，SnailJob 留 H4 评估）。
2. 对账范围"最近 N 分钟有 flow"？——**默认 N=30**。
3. 补偿 max_retry？——**默认 5**（DB 已有该字段默认值）。

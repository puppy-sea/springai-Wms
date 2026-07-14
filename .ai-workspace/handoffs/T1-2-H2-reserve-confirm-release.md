# Handoff T1-2-H2：核心预占服务业务编排（reserve / confirm / release）

> 阶段：T1-2 第 2 个 handoff
> 产物类型：实现任务包（handoffs/）
> 日期：2026-07-08
> 上游：`designs/T0-2-module1-core-transaction.md` v2.0（§2 预占时序 / §3 TTLvs确认 / §5 接口异常码）
> 基座依赖：Handoff-1 已完成并验证（Lua/CAS/幂等基座 + 13 单测绿）
> 执行者：Claude Code（实现侧）
> 状态：**待执行**

---

## 0. 一句话目标

基于 H1 基座，落地 `InventoryReservationService` 的 **reserve / confirm / release** 三个业务方法，含 S16 双层 CAS、H1 第三态 SELECT、S15 待通知事件落盘。**不引 MQ / 不做补偿 Job / 不做脑裂保护 / 不做差异单**（皆 H3）。

---

## 1. MUST DO

### 1.1 请求/响应 DTO（bo/vo）
- `ReserveRequest`（orderId, orderNo, warehouseId, ownerId, items:List<{skuId,qty,goodsStatus,orderItemId,categoryId,productId}>, businessNo, expireSeconds）
- `ReserveResult`（reservationNos, flowId, items before/after）
- `ConfirmRequest`（orderId, businessNo）
- `ConfirmResult`（orderId, flowId, confirmedReservationIds）
- `ReleaseRequest`（orderId, businessNo, reason:CANCEL/TIMEOUT/DAMAGE）
- `ReleaseResult`（orderId, flowId, revertedItems）
- 幂等键由 Service 内部按 `orderId:operationType:businessNo` 构造，请求只需 businessNo。

### 1.2 `InventoryReservationService` 实现
接口已在 H1 §5.1 声明（reserve/confirm/release/reportShortPick/batchRelease）。H2 实现 **reserve/confirm/release**；`reportShortPick`/`batchRelease` 留 H3（默认抛 `UnsupportedOperationException`）。

#### reserve（v2.0 §2）
1. 构造 `idempotentKey = orderId:PREEMPT:businessNo`
2. `InventoryKeys.build(items)` → canonical keys + itemsJson（R3 排序）
3. `IdempotentService.tryAcquire`：
   - `EXISTING` → 原样回放首次结果（IDEMPOTENT_HIT 语义，但不抛异常，返回首次 ReserveResult；若首次失败则抛对应码）
   - `PROCESSING/TAKEOVER_FAILED` → 抛 `PROCESSING_IN_PROGRESS`
   - `FIRST/TAKEOVER` → 继续
4. `Lock4j` 加锁 `reservation:orderId`（acquire-timeout 3s, expire 30s）；加锁失败抛 `LOCK_TIMEOUT`
5. 加锁后双检幂等（防并发双写）
6. `InventoryLuaExecutor.executeReserve` → Lua All-or-Nothing 扣减 Redis available
   - `STOCK_INSUFFICIENT` → `markFail` + 抛（整单失败，S3）
   - `KEYS_ORDER_MISMATCH` → 抛（系统级，告警）
7. 落库（**同事务内 DB 操作，Redis 已扣不可逆**，DB 落库用 `TransactionTemplate`，不包 Redis）：
   - 批量 insert `wms_stock_reservation`（每 order_item 一条，status=1 PENDING, version=0, revert_applied=0, idempotent_key, expire_time, last_op=PREEMPT, reserved_qty=requestQty）
   - 批量 insert `wms_inventory_flow`（operation_type=DECREASE/LOCK，before/after available 取 Lua 结果）
   - CAS `wms_outbound_order` order_status 0(新建)→2(预占成功) WHERE id=? AND order_status=0 AND version=?；affected=0 → 抛 `CAS_CONFLICT`（订单已被改）
   - CAS 批量 `wms_outbound_order_item` item_status 0→2 + reserved_qty（用 LambdaUpdate + version 条件）
8. `markSuccess(idempotentKey, "OK", msg, canonicalItemsJson)`
9. 返回 ReserveResult

#### confirm（v2.0 §3 分支A）
1. `idempotentKey = orderId:CONFIRM:businessNo`，tryAcquire（同上分支）
2. **订单级 CAS**：`wms_outbound_order` order_status 2→3(拣货中/已确认) WHERE id=? AND order_status=2 AND version=?
   - `affected=0` → **H1 第三态**：SELECT order_status →
     - =3 → 抛 `ORDER_ALREADY_CONFIRMED`（幂等命中，但走幂等表更优先；此处是并发兜底）
     - =6 → 抛 `ORDER_ALREADY_RELEASED`
     - 其它 → 抛 `UNKNOWN_STATE`（告警）
3. affected=1 → 批量 CAS `wms_stock_reservation` 1→3（已确认扣减，confirm_time, last_op=CONFIRM）+ 批量 insert flow（CONFIRM，available 不变 before=after）
4. `markSuccess`
5. 返回 ConfirmResult
> confirm **不调用 Lua**（available 在预占时已扣，宪法 §0.1）

#### release（v2.0 §3 分支B + R1）
1. `idempotentKey = orderId:RELEASE:businessNo`，tryAcquire
2. **订单级 CAS**：`wms_outbound_order` order_status 2→6(已取消) WHERE id=? AND order_status=2 AND version=?
   - `affected=0` → H1 第三态 SELECT：=3 → `ORDER_ALREADY_CONFIRMED`（释放无效）；=6 → `ORDER_ALREADY_RELEASED`（幂等返回成功，不抛）；其它 → `UNKNOWN_STATE`
3. affected=1 → 批量 CAS reservation 1→4（已释放，release_time, last_op=RELEASE）+ **Lua `executeRelease` 回加 available**
   - Lua 回加**成功** → 批量 `UPDATE reservation SET revert_applied=1` + insert flow（RELEASE，before/after）
   - Lua 回加**失败**（R1）→ insert flow(RELEASE) + `revert_applied=0` + **写 `wms_inventory_compensate` RELEASE_REVERT_PENDING 事件**（event_id=bizKey, payload=itemsJson, sla_deadline=now+60s）+ 抛 `RELEASE_REVERT_DEFERRED`（已释放，回加延迟补偿；补偿 Job 在 H3）
4. `markSuccess`
5. 返回 ReleaseResult

### 1.3 Controller（冒烟端点）
- `InventoryReservationController`：POST `/wms/reservation/reserve` / `/confirm` / `/release`，返回 `R<T>`，`@SaCheckPermission` 占位（先 `@SaCheckLogin`）。
- 仅供冒烟，不做分页查询。

### 1.4 集成测试（Redis + DB 真打）
- `InventoryReservationServiceIT`（`@Tag("local")`，复用 DbTestBase 思路 + 真 Redisson）：
  1. 预置：Redis `stock:sku:1=100`，DB 插入 wms_outbound_order(0新建)+items
  2. reserve(items=[{1,3}]) → 成功，Redis sku1=97，reservation PENDING，order 2，flow 一条
  3. reserve 重复（同 idempotent）→ 原样回放，Redis 不再扣
  4. reserve 缺货 [{1,999}] → STOCK_INSUFFICIENT，Redis 不变
  5. confirm → order 3，reservation 3，available 不变(97)
  6. confirm 重复 → IDEMPOTENT_HIT/ALREADY_CONFIRMED
  7. release（对另一单）→ order 6，reservation 4，available 回加
  8. confirm vs release 竞争（同单两线程）→ 一个成功一个 ALREADY_*，available 最终一致

### 1.5 自审
- 跑全部 H1+H2 测试绿；按 CLAUDE.md 输出 6 项。

---

## 2. MUST NOT DO

- ❌ 不引 `spring-boot-starter-amqp` / spring-ai / es / canal
- ❌ 不实现 MQ 真发送（reserve 第 9 步前的"通知下游"在 H2 是**no-op 日志 + TODO**，H3 接 amqp）
- ❌ 不实现 R1 补偿 Job（只写 RELEASE_REVERT_PENDING 事件）
- ❌ 不实现 R2 心跳定时器/扫表 Job（tryAcquire 的一次性接管已在 H1）
- ❌ 不实现 R4 脑裂保护模式
- ❌ 不实现 R6 `reportShortPick` 业务流转 / H2 `batchRelease`
- ❌ 不在 `@Transactional` 中包 Redis Lua 调用（Lua 在事务外，DB 落库用 TransactionTemplate）
- ❌ 不用 `RedisTemplate`（用 H1 的 InventoryLuaExecutor/Redisson）
- ❌ 不在热路径 UPDATE `wms_inventory`（Redis 为操作源，flow 为真源，wms_inventory 由 H3 对账 Job 同步——宪法 C1）
- ❌ 不脑补表结构（实体已对齐 DDL）

---

## 3. 输入与约束

- 设计：`designs/T0-2-module1-core-transaction.md` v2.0 §2/§3/§5
- 宪法：C1(禁行锁/Lua) C2(禁大事务包Redis) C3(flow不可变) C4(对账真源,本handoff只写flow) C5(幂等) F1(R/ServiceException) F2(Redisson) O1(埋点)
- 编码规范：ServiceImpl+XML(复杂SQL) / `log.info`+kv+MDC / 命名若依
- H1 已就位：ReservationErrorCode(14码) / WmsExceptions / InventoryLuaExecutor / InventoryKeys / IdempotentService / 8 实体+Mapper+CAS XML / WmsBaseEntity

### 关键不变量（编码时死守）
1. **Lua 在 DB 事务外**：先 Lua 扣 Redis（成功不可逆），再 TransactionTemplate 落 DB；DB 落库失败时 Redis 已扣 → 依赖 flow + 对账兜底（与 S15 同源思想）。**不得为"DB 失败回滚 Redis"而把 Lua 包进事务**。
2. **CAS 副作用后置**：release 的 Lua 回加严格在 order CAS affected=1 之后；affected=0 绝不回加。
3. **confirm 不动 Redis available**。
4. **幂等键三段式**：`orderId:operationType:businessNo`，operationType ∈ PREEMPT/CONFIRM/RELEASE。
5. **flow 单向追加**：只 insert，不 update/delete。

---

## 4. 交付文件清单

```
ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/
  domain/bo/ReserveRequest.java  ConfirmRequest.java  ReleaseRequest.java
  domain/vo/ReserveResult.java   ConfirmResult.java   ReleaseResult.java
  service/InventoryReservationService.java  (接口, H1 已声明, 此处补方法签名对齐BO/VO)
  service/impl/InventoryReservationServiceImpl.java
  controller/InventoryReservationController.java
ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/service/InventoryReservationServiceIT.java
```

---

## 5. 验收标准（DoD）

1. reserve 成功：Redis available 扣减 + reservation(PENDING)+flow 落库 + order 0→2，单测/IT 验证。
2. reserve 缺货：抛 STOCK_INSUFFICIENT，Redis 不变（All-or-Nothing 真生效）。
3. reserve 重复：幂等命中原样回放，Redis/DB 无二次副作用。
4. confirm：order 2→3 + reservation 1→3 + flow，**available 不变**。
5. confirm 重复/并发：返回 ALREADY_CONFIRMED，不二次确认。
6. release：order 2→6 + reservation 1→4 + Lua 回加 available + flow。
7. release Lua 回加失败（注入失败）：写 RELEASE_REVERT_PENDING 事件 + revert_applied=0 + 抛 RELEASE_REVERT_DEFERRED。
8. confirm vs release 并发：一个成功一个 ALREADY_*，available 最终一致（不超卖/不双扣）。
9. H1 全部单测仍绿（回归）。
10. 宪法合规：无 @Transactional 包 Lua；无 RedisTemplate；热路径不 UPDATE wms_inventory；flow 仅 insert。

---

## 6. 风险与未覆盖（明示）

| 项 | H2 状态 | H3 |
|---|---|---|
| MQ 真发送 / S15 待通知重发 | no-op 日志 stub | 接 amqp + 补偿 Job |
| R1 补偿 Job（重试回加） | 只写事件 | Job 处理 |
| R2 心跳/扫表 | 一次性接管已生效 | 定时器+扫表 |
| R4 脑裂保护模式 | 不实现 | 实现 |
| R6 差异单 / batchRelease | 不实现 | 实现 |
| wms_inventory 同步 | 不动 | 对账 Job 从 flow 同步 |
| TTL 释放触发 | release 方法可被外部调 | keyspace 通知+扫表 Job 触发 |

---

## 7. 待执行者确认的歧义

1. confirm 的 order_status 目标值：用 3(拣货中) 作为"已确认扣减"语义？——**默认 3**，无异议则执行。
2. release 的 order_status 目标值：用 6(已取消)？——**默认 6**。
3. reserve 第 9 步前的"通知下游"在 H2 是 no-op 日志？——**默认是**，H3 接 MQ。

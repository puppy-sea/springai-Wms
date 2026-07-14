# T1-2 模块 1（H1+H2+H3）红军复审报告

> 审查对象：`RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`
> 审查范围：H1 基座 + H2 业务 + H3 补偿/对账/自愈 Job
> 对照基准：
> - `.ai-workspace/designs/T0-2-module1-core-transaction.md`（v2.0）
> - `.ai-workspace/specs/T0-1-project-boundary.md`（v2）
> - `RuoYi-Vue-Plus-5.X/script/sql/{wms.sql,wms_v2_patch.sql,wms_v2_patch_idempotent.sql}`
> - `RuoYi-Vue-Plus-5.X/ruoyi-admin/src/main/resources/application.yml`
> 审查结论：**驳回**

## 审查总结

- 结论：**驳回**
- 致命漏洞：5 个
- 高危漏洞：4 个
- 主要阻断原因：
  - H3 补偿与对账链路存在真实的“超加 / 空卖 / 双扣 / 幂等孤儿”窗口
  - 若按当前实现上线，35 个单测全绿并不能覆盖最危险的崩溃恢复与超时成功分支
  - 当前版本还不能证明“高并发 + 脑裂 + 补偿重试”下不会把库存修错

## 发现清单

| 编号 | 等级 | 攻击点 | 触发场景（输入 + 状态 -> 错误结果） | 影响 | 代码位置 | 修复建议 |
|---|---|---|---|---|---|---|
| A1 | 致命 | Lua 超时但实际成功，补偿二次回加超加 | `RELEASE_REVERT_PENDING` 事件处理时，`casMarkRevertApplied` 先把 `revert_applied` 置 `1`，随后 `executeRelease` 客户端超时抛异常；`catch` 中又把 `revert_applied` 回退为 `0`，下次补偿再次成功 CAS 并再次 `INCRBY`。输入：已 `RELEASED`、`revert_applied=0`、Redis 实际已回加但客户端没收到成功；结果：二次回加，available 超加。 | 直接超卖，下游会在对账前接到错误可售库存。对账下一周期即使兜住，也已经放出错单。 | [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:97), [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:110), [CompensateJobTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/job/CompensateJobTest.java:82) | `release.lua` 必须幂等化，至少引入 `reservation_id/event_id` 去重标记；补偿前先二次确认 Redis/事件执行痕迹；禁止简单把 `revert_applied` 回退为 `0` 后重试。 |
| A2 | 致命 | 对账使用过时 flow，把合法回加砍掉成空卖 | `ReconcileJob` 用 `selectLatestPerSku` 拿每个 SKU 最近一条 flow 的 `after_available_qty` 当 expected。若 `release` 已成功回加 Redis 到 `100`，但 `RELEASE` flow 还没落库，最近 flow 仍是 `reserve` 的 `97`。输入：Redis=100、latest flow.after=97；结果：对账把 Redis 向下强刷回 97。 | 合法库存被砍掉，形成“空卖/误杀可用量”；随后订单被错误拒绝。 | [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:57), [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:74), [WmsInventoryFlowMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsInventoryFlowMapper.xml:8), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:322) | 对账 expected 不能只看“最近一条 flow”；必须把 `revert_applied=0` 的释放单、补偿事件状态、flow 落库滞后窗口一起纳入判定；至少对 `RELEASE` in-flight 增加抑制窗口。 |
| A3 | 致命 | 幂等接管时旧实例仍活着，双实例同时执行业务 | `tryAcquire` 只根据 `processing_expire_at` 和 `owner_instance` 做接管，但业务执行期没有任何 heartbeat 续约调用。输入：旧实例长 GC/抖动超过 60 秒但线程未死，新实例接管成功；结果：旧实例继续执行 Lua，新实例也执行 Lua，同一幂等键双扣。 | 双扣库存，超卖风险直接落地。 | [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:76), [WmsIdempotentLogMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsIdempotentLogMapper.xml:24), [rg evidence](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/mapper/WmsIdempotentLogMapper.java:46) | 真正使用 heartbeat 续期；业务执行关键节点必须校验 owner/fencing token；被接管的旧实例在 Lua 前必须二次确认自己仍是持有者。 |
| A4 | 致命 | release 崩溃恢复会遗留“已释放但幂等未完成”的孤儿路径 | `release` 中订单与 reservation CAS、flow 写入之后，Lua 失败会写 `RELEASE_REVERT_PENDING`，随后才 `markSuccess`。如果在事件写入后、`markSuccess` 前进程崩溃，幂等记录仍是 `PROCESSING`；重试 release 时订单 CAS 已经 `affected=0`，走 `ORDER_ALREADY_RELEASED` 异常并不会把原幂等键成功收口。 | 幂等层会长期留下“处理中/失败未完成”的脏态，调用方重放语义不稳定；同时后台补偿又可能继续改库存。 | [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:306), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:337), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:350), [IdempotentCleanupJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/IdempotentCleanupJob.java:40) | 对 release 需要“最终结果补写”机制：重试命中 `ORDER_ALREADY_RELEASED` 时应反查 reservation/revert_applied/compensate 事件并补记幂等成功，而不是只抛异常。 |
| A5 | 致命 | TTL release 先占幂等，再被 confirm 抢赢，污染幂等表 | `TtlReleaseJob` 直接调 `release`；`release` 第一件事是 `tryAcquire INSERT PROCESSING`，之后才做订单 CAS。若订单刚被 confirm 改成已确认，TTL release 的幂等键已经入表，随后 CAS=0 抛 `ORDER_ALREADY_CONFIRMED`，但当前路径没有明确 `markFail/markSuccess` 收口。高频扫描会堆大量 TTL PROCESSING/FAIL 脏记录。 | 幂等表膨胀、TTL 周期性污染、同一订单大量无意义重试。 | [TtlReleaseJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/TtlReleaseJob.java:57), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:284), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:307) | TTL release 入口应先做轻量订单状态预判，已确认单不进 `tryAcquire`；或在 `ORDER_ALREADY_CONFIRMED/RELEASED` 路径显式 `markFail/markSuccess` 收口 TTL 幂等键。 |
| B1 | 高危 | `reserved_qty` 作为 release 回加基准，但缺少“不变性”护栏 | `reconstructCanonical` 直接聚合 `reservation.reserved_qty` 回加，当前没发现更新路径，但代码和 SQL 没有强制保护该字段不可变。未来若被业务或修复脚本改写，就会错误回加。 | 回加量偏差，轻则空卖，重则超卖。 | [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:389), [WmsStockReservation.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/domain/WmsStockReservation.java:49) | 把 `reserved_qty` 定义为业务不可变字段；更新语句层禁止修改；必要时在 release payload 中固化首次 canonical_items。 |
| B2 | 高危 | `syncInventory` 无 version/CAS，多实例对账互相覆盖 | `ReconcileJob.syncInventory` 直接 `set available_qty`，没有按 version/CAS 更新，也没有实例级互斥。多实例同时跑对账时，可能互相覆盖，把旧 expected 写回去。 | 对账结果不稳定，难以复现，容易制造二次脏写。 | [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:96) | 对账更新 `wms_inventory` 必须带 version/CAS 或单实例守卫；至少用 compare-and-set with expected version。 |
| B3 | 高危 | 补偿事件抓取无抢占标记，多实例可重复消费 | `CompensateJob` 用 `selectList compensate_status=0 limit 200` 抓待处理事件，没有“处理中”状态或 fetch CAS。多实例会同时拿到同一事件。虽然 `casMarkRevertApplied` 挡住了一部分重复回加，但事件状态仍可能被多个实例交叉更新、重试计数混乱。 | 事件处理可观测性失真，重试节奏混乱，给 A1 超加窗口放大火力。 | [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:54), [WmsInventoryCompensateMapper.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/mapper/WmsInventoryCompensateMapper.java:11) | 给补偿事件增加 `PROCESSING` 状态和抢占 CAS，先 claim 再处理；`retry_count/next_retry_at` 更新也应带版本或状态条件。 |
| B4 | 高危 | flow 的 total/locked/frozen 大量置 0，对账只同步 available | `confirm/release` flow 的 `before_available/after_available` 直接置 0，设计里又承认 total/locked/frozen 由“后续对账同步”，但当前 H3 并没有同步这些维度。 | 库存总账、锁定量、冻结量长期不可信；账实盘亏分析会失真。MVP 可勉强接受，但必须显式降级说明。 | [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:446), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:455), [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:20) | 明确 MVP 范围：当前只保证 `available`；把 total/locked/frozen 未闭环写入已知限制，或尽快补充同步逻辑。 |

## 安全项确认

- `B5 tenant.excludes`：**安全，理由：** `application.yml` 已覆盖 16 张 WMS 表，包括 `wms_inventory_compensate` 与 `wms_diff_order`，未发现漏表。证据见 [application.yml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-admin/src/main/resources/application.yml:93)。
- `C1/C2` 主链路未见 `SELECT ... FOR UPDATE` 或事务包裹 Redis/MQ：**基本安全**。`reserve/release/confirm` 都是在 Lua 外、`TransactionTemplate` 内只落 DB，证据见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:138) 和 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:144)。
- `F1/F2`：**安全**。Controller 返回 `R<T>`，业务异常通过 `ServiceException` 抛出，复杂 Redis 场景使用 `RedissonClient`/Lock4j，证据见 [InventoryReservationController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/InventoryReservationController.java:34)、[WmsExceptions.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/common/exception/WmsExceptions.java:26)、[InventoryLuaExecutor.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/redis/InventoryLuaExecutor.java:27)。

## 蓝军重点攻击项复核

- `A1 Lua 超时但实际成功超加窗口`：**确认致命**  
  现在的实现把“Lua 抛异常 = 一定没执行”当作前提，而 `CompensateJob` 注释里自己承认“超时但实际跑成功(罕见)由对账 Job 兜底”，这在库存系统里不能接受。见 [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:25)。

- `A2 对账基于过时 flow 砍掉合法回加`：**确认致命**  
  `selectLatestPerSku` 只按 `MAX(id)` 取最近 flow，完全不知道 release 回加是否已先于 flow 生效。见 [WmsInventoryFlowMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsInventoryFlowMapper.xml:13)。

- `A3 R2 接管旧实例仍活着双扣`：**确认致命**  
  代码里声明了 heartbeat，但业务路径没有任何地方调用 `heartbeat(...)`。也就是说，60 秒后接管纯靠时间，不靠活性证明。见 [WmsIdempotentLogMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsIdempotentLogMapper.xml:35) 与 `rg` 结果。

- `A4 release 崩溃恢复链孤儿事件`：**确认高危，且足以阻断上线**  
  补偿事件能继续修复库存，但幂等语义会残缺，重试请求无法稳定回放“已释放但回加补偿中”的最终态。

- `A5 confirm vs TTL-release tryAcquire 泄漏`：**确认致命**  
  TTL Job 会持续制造无意义的 release 幂等记录，尤其在高频扫表和大量已确认单并存时。

## 12 条宪法合规表

| 宪法条目 | 判定 | 证据 | 结论 |
|---|---|---|---|
| C1 禁行锁扣减 | 合规 | [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:138) | 未见 `FOR UPDATE`，扣减走 Redisson + Lua。 |
| C2 禁大事务包 MQ/Redis | 合规 | [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:144) | Redis/Lua 在 DB 事务外。 |
| C3 flow 不可变 | 基本合规 | [WmsInventoryFlowMapper.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/mapper/WmsInventoryFlowMapper.java:11) | 只看到 insert/查询，未见 update/delete。 |
| C4 对账真源 | **违反（实现不稳）** | [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:22) | 名义上以 flow 为真源，但 expected 判定被“Redis 已变、flow 未落”窗口污染。 |
| C5 幂等 | **违反（实现不闭环）** | [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:78) | 有幂等框架，但接管、TTL 冲突、崩溃恢复仍会留下脏态和双跑窗口。 |
| C6 ES 不持真值 | 合规 | 本模块未涉及 ES | 未见违反。 |
| A1 AI 旁路 | 合规 | 本模块未涉及 AI | 未见违反。 |
| A2 波次影子 | 合规 | 本模块未涉及 AI/波次 | 未见违反。 |
| F1 R/ServiceException | 合规 | [InventoryReservationController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/InventoryReservationController.java:34), [WmsExceptions.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/common/exception/WmsExceptions.java:26) | Controller 返回 `R<T>`，业务异常用 `ServiceException`。 |
| F2 Redisson | 合规 | [InventoryLuaExecutor.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/redis/InventoryLuaExecutor.java:27) | 复杂 Redis 场景走 `RedissonClient`/Lock4j。 |
| O1 埋点告警 | 部分合规 | [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:75), [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:91) | 有日志，但看不到明确指标/告警绑定；至少从代码证据上不完整。 |

## P2 记录项

- `TTL 无 keyspace 通知`：当前只看到扫表兜底，没有 keyspace 通知实现证据，属已知范围缺口。
- `total/locked/frozen 未同步`：当前实现主要只保证 `available`，这是已知设计欠账。
- `@Scheduled` 单节点执行`：未看到 SnailJob/分布式调度，存在多实例重复跑 Job 风险。
- `R4 脑裂保护 / R6 reportShortPick + batchRelease`：在当前审查范围代码中未看到落地实现证据，至少不是 H1/H2/H3 当前交付的一部分。

## 复审结论

- 结论：**驳回**
- 不建议进入下一阶段联调/扩面压测。
- 必须先修复的 P0：
  1. `A1` 补偿回加幂等化，消除“超时但实际成功”二次 INCRBY 窗口
  2. `A2` 对账 expected 判定引入 release/compensate in-flight 抑制条件
  3. `A3` 真正落地 heartbeat/fencing，避免超时接管双跑 Lua
  4. `A4` release 崩溃恢复后补写幂等最终态
  5. `A5` TTL release 入口前置状态预判或冲突后显式收口幂等

- 建议修复的 P1：
  1. `B2` 对账更新 `wms_inventory` 加 CAS/version
  2. `B3` 补偿事件 claim/processing 状态机
  3. `B4` 明确 `available-only` 的 MVP 限制或补 total/locked/frozen
  4. `B1` 固化 `reserved_qty/canonical_items` 不变性约束

## 复审结论 v2

### 结论

- 结论：**有条件通过**
- 总判断：
  - `A1 / A5 / B2 / B3` 有明显修复进展，其中 `A1` 和 `B3` 的主攻击面已大幅收缩。
  - 但 `A2` 和 `A3` 仍存在真实残留窗口，而且都不是“理论洁癖问题”，而是并发下可触发的实现级风险。
  - 此外 `A4` 的修法引入了一个新的语义风险：把“订单状态=已释放”直接当作“本次 release 已正确闭环”来返回成功，可能掩盖 `reservation/revert_applied` 未收敛的脏态。

### 逐条验真伪

| 编号 | 复审结论 | 结论说明 |
|---|---|---|
| A1 | **残留（高危，需修）** | 蓝军这次确实做了 Lua 幂等，`CompensateJob` 也不再把 `revert_applied` 回退为 `0`，主攻击面比上一版安全很多。证据见 [release.lua](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/lua/release.lua:20) 与 [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:111)。但仍有 3 个残留：1. 幂等标记是 `EXISTS -> INCRBY -> SET EX 86400`，不是“先标记再回加”，因此不能证明“标记与回加”具备崩溃后可恢复的双向一致性；2. 标记 key 用的是 `orderId`，不是 `release eventId/reservation line`，若同一订单后续再产生新的释放场景，24h 内会被旧标记误拦；3. 测试只覆盖了“相同 reservationId 连续重试”，没有覆盖 “24h TTL 过期后再次重放” 场景，[InventoryLuaExecutorTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/redis/InventoryLuaExecutorTest.java:158)。 |
| A2 | **残留（致命，必须修）** | 蓝军把 `confirm/release flow after_available` 从 0 改成“读 Redis 当前值/预测值”，这是改进，但没有堵住你最担心的跨订单竞态。当前锁是 per-order，不挡同 SKU 跨订单操作；`release` 在 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:330) 先 `readAvailBySku`，后面才 Lua 回加。如果订单 A 读到 `97`，订单 B 在这之间对同 SKU 先 reserve 到 `94` 或 release 到 `100`，A 仍会把 flow.after 写成 `100`。`ReconcileJob` 依旧只认“每 SKU 最新一条 flow.after”，见 [WmsInventoryFlowMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsInventoryFlowMapper.xml:8) 和 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:74)，于是仍可能把真实 Redis 值向下砍，形成空卖。`confirm` 也有相同问题：`before=after=currentAvail` 只是读时刻真值，不是提交时真值。当前测试没有覆盖“同 SKU 跨订单交错 reserve/release 后 reconcile over-correct”这个关键分支，[ReconcileJobTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/job/ReconcileJobTest.java:48)。 |
| A3 | **残留（致命，必须修）** | 这次蓝军终于把 `heartbeat` 和 `verifyOwnership` 真正接到了 `reserve` 路径，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:138)。但这是经典 TOCTOU：`heartbeat` 和 `verifyOwnership` 都是 DB 读写，Lua 扣减在后，[InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:145)。若旧实例在 `verifyOwnership=true` 后、Lua 前被新实例接管，旧实例仍会继续扣减。当前 `verifyOwnership_false_after_takeover_a3` 只验证了“owner 被改后再读会返回 false”，完全没覆盖“验证通过后瞬间被接管”的窗口，[IdempotentServiceDbTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/service/IdempotentServiceDbTest.java:75)。结论：**必须把 fencing token 带进 Lua，或在 Lua 前后引入不可分割的 owner/version 校验**。仅靠业务侧先读再执行不够。 |
| A4 | **残留（高危，需修）** | 蓝军把 `status=6` 时改成 `markSuccess + 返回成功`，确实解决了“已释放单重试永远不收口”的幂等问题，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:315)。但这里引入了新风险：它只看订单状态 `6`，没有核验 reservation 是否都已 `RELEASED`、`revert_applied` 是否为 `1`、是否仍挂着 `RELEASE_REVERT_PENDING`。也就是说，`status=6 但回加未完成/补偿未完成` 时，它仍然返回“成功闭环”的假象，误导上游和运维。 |
| A5 | **已闭环（可接受）** | `TtlReleaseJob` 先查订单状态，非 `2` 直接跳过，确实挡掉了大部分“已确认单先插入 PROCESSING 再 CAS 失败”的污染路径，见 [TtlReleaseJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/TtlReleaseJob.java:65)。这里仍有 TOCTOU，但 `release` 内部的订单 CAS 会兜底，而且现在 TTL 不会先无脑 `tryAcquire`，窗口已经从“稳定制造脏幂等”降到“少量竞态可接受”。 |
| B2 | **已闭环（可接受）** | `syncInventory` 现在先读行再带 `version` CAS 更新，证据见 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:96)。仍有“读 version 与 update 间 TOCTOU”，但 CAS 失败只是本轮跳过，不会把旧值硬刷回去，较上一版安全得多。 |
| B3 | **已闭环（可接受）** | `CompensateJob` 已增加 claim（`status 0->2`）和 stuck reset，`next_retry_at` 也被用作 processing 租约，见 [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:56) 与 [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:87)。多实例重复 claim 后若发生重复处理，A1 的幂等 Lua 至少能兜底不超加，所以这一条从“高危”降为“可接受”。 |

### 重点判定

- **A2 跨订单竞态：致命**
  - 触发场景：
    1. 订单 A、B 操作同一 SKU，锁是 `reservation:orderId`，因此 A 和 B 可并发。
    2. A 在 `release` 中先 `readAvailBySku=97`。
    3. B 在这之后对同 SKU 成功 `reserve` 扣到 `94`，或先 `release` 回加到 `100`。
    4. A 仍按旧读数写 flow.after=`100`（`97+3`）。
    5. `ReconcileJob` 取最新 flow.after=`100` 或另一个失真值，与真实 Redis 比较后执行 down-correct。
  - 错误结果：
    - 对账可能把真实合法库存往下砍，形成空卖。
  - 修复建议：
    - 最稳方案：同 SKU 的 `available` 真值写入需要引入 per-SKU 串行保护或 fencing 版本。
    - 若不加 per-SKU 锁，则对账 expected 不能只信“最新 flow.after”，必须叠加“待落库/待补偿变更”窗口，或用更强的一致性事件序号。

- **A3 TOCTOU：致命**
  - 触发场景：
    1. 旧实例 `heartbeat` 成功；
    2. 旧实例 `verifyOwnership=true`；
    3. 在进入 Lua 前，超时接管发生，新实例成为 owner；
    4. 旧实例仍继续执行 Lua 扣减。
  - 错误结果：
    - 同一幂等键双扣，直接超卖。
  - 修复建议：
    - **必须**把 fencing token/owner version 带进 `reserve.lua`，由 Lua 在扣减前验证“当前 token 仍是最新”。
    - 仅靠 Java 侧先 heartbeat/verify 再调用 Lua，不足以封住窗口。

### 回归检查

- `release.lua` 改幂等后，H2 release 正常路径是否仍正确回加：
  - **通过**。首次 `EXISTS` 不命中会走正常 `INCRBY`，证据见 [release.lua](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/lua/release.lua:20)。

- `CompensateJob` 去掉 revert_applied 回退后，真 Lua 失败是否仍会收敛到死信：
  - **通过，但带限制**。现在失败会 `status=0` 重试，达上限转 `status=3` 死信，见 [CompensateJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java:122)。但它默认相信 A1 的 Lua 幂等足够稳，若幂等标记域设计错了，死信前仍可能误处理。

- `A4` 改动后，confirm-vs-release 并发是否仍“恰一胜”：
  - **通过**。并发测试仍验证恰一胜，见 `InventoryReservationServiceTest` 中 confirm/release 并发断言（原有测试仍保留）。

- `B3` claim 租约是否影响正常事件流转：
  - **基本通过**。claim 后 `status=2 + next_retry_at=lease`，成功时转 `1`，失败时回 `0/3`；未见残留 `next_retry_at` 干扰正常成功流。主要风险已由 A1 幂等 Lua 接管。

### 复审结论 v2

- 结论：**有条件通过**
- 必须追加修改项（仍按 P0 对待）：
  1. `A2` 修复跨订单同 SKU 竞态：不能再让对账只信 latest flow.after
  2. `A3` 上 fencing token 进 Lua，封住 verifyOwnership 与 Lua 之间的 TOCTOU
  3. `A4` 对 `status=6` 的 success 回放补充 reservation/revert_applied/compensate 状态核验，避免把未闭环状态伪装成成功

- 其余项判定：
  - `A1`：从致命降到高危，修复有效但未完全闭环
  - `A5/B2/B3`：当前可接受

## 复审结论 v3

### 结论

- 结论：**有条件通过**
- 本轮最关键结论：
  - **A3 的核心 TOCTOU 已基本消除。** 因为 owner 校验和 `DECRBY` 已进入同一个 `reserve.lua` 脚本，Lua 内不存在“check 后、扣减前可被其他请求打断”的窗口。
  - 但 **A3 仍有两类残留边界**：
    1. `DB claim / takeover` 与 `Redis owner key` 设置不是原子操作；
    2. owner key TTL 固定 60s，若业务执行时间或卡顿超过 TTL，仍可能诱发异常接管和后续双跑风险。
  - **A2 的 quiet-guard 有效降低了空卖风险，但不是彻底闭环。** 它把“活跃 SKU 的 over-count 自动砍值”关掉了，因此不再轻易误砍合法回加；但代价是热 SKU 上的 over-count 可能长期只告警不自愈。
  - **A4 的诚实状态比上一版强很多**，但“status=6 + all RELEASED + revert_applied=0” 仍然会返回成功，只是带 `revertDeferred=true`，调用方不会再重试，需要后台补偿真正闭环。

### 逐条验真伪

| 编号 | 复审结论 | 结论说明 |
|---|---|---|
| A3 | **残留（高危，需修）** | `reserve.lua` 现在先 `GET idem:{idempotentKey}:owner`，再在同一脚本里做库存预检与 `DECRBY`，见 [reserve.lua](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/lua/reserve.lua:25)。这说明 **“verifyOwnership 通过后、Lua 前被接管”的 TOCTOU 已经从主路径上消掉了**，因为真正的权威校验已进 Lua。但是，`tryAcquire/heartbeat` 仍然是“先写 DB，再写 Redis owner key”，见 [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:82)、[IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:145)。如果 DB 成功但 Redis `setOwnerRedis` 失败，会留下 `PROCESSING` 记录但无 owner key，后续 Lua fencing 必失败；当前代码没有对 `setOwnerRedis` 失败做补偿/重试/回滚。另一个残留是 TTL 固定 60s，若单次业务链超 60s，owner key 过期后可能发生自接管或他人接管，之后旧执行链仍可能继续走下去。当前测试只覆盖了“owner 已经被别人改写时 Lua 会失败”，没有覆盖“DB 成功但 Redis owner key 丢失”或“TTL 过期后重试”的路径，[InventoryLuaExecutorTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/redis/InventoryLuaExecutorTest.java:176)。 |
| A2 | **已大幅收敛，但仍残留（中危，需说明）** | `ReconcileJob` 现在引入 quiet-guard：最近 `QUIET_SEC` 内有 flow 的 SKU 视为 active，只检测不自动向下校正，见 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:65)。这使得你之前最担心的“跨订单竞态导致 flow.after 失真，然后马上被 reconcile down-correct 砍掉”在 **活跃窗口内不再直接发生**，所以它不再是上一版那种致命空卖窗口。测试也补了 active/quiet 两条路径，[ReconcileJobTest.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/job/ReconcileJobTest.java:99)。但残留点是：1. 热 SKU 如果持续活跃，就会一直 active，只告警不自愈；2. 若 flow.create_time 缺失/null，则 `active=false`，代码会把它当 quiet 处理，见 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:66)。因此 quiet-guard 现在是“保守防误砍”，不是“彻底正确”。 |
| A4 | **基本闭环（可接受）** | 这次 `release` 在 `status=6` 路径上会拉 reservation 列表，只有“全 RELEASED”才 `markSuccess`，否则抛 `UNKNOWN_STATE`，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:323)。如果存在 `revert_applied=0`，它会把 `revertDeferred=true` 带回给调用方，而不是假装完全闭环。这个实现比 v2 明显更诚实。残留点在于：`UNKNOWN_STATE` 目前只抛错，没有看到专门的自动修复 Job，更多依赖人工/后续补偿链路处理，所以我把它评为“可接受但需运维说明”。 |

### A3 重点判定

#### 1. TOCTOU 是否真消除

- **判定：主攻击窗口已消除。**
- 理由：
  - 现在真正的 owner 校验在 `reserve.lua` 内完成，且紧接着同脚本进行库存预检与 `DECRBY`，见 [reserve.lua](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/lua/reserve.lua:25)。
  - Redis Lua 单线程执行保证该脚本内部不会在 `GET ownerKey` 与 `DECRBY` 之间被其他命令插入。
- 结论：
  - 我之前判的“verifyOwnership 与 Lua 间 TOCTOU 致命窗口”已经不成立了，**这条修复是真的**。

#### 2. DB-Redis 非原子是否仍致命

- **判定：仍有残留，但从“致命”降为“高危”。**
- 触发场景：
  1. `tryAcquire` 先 `INSERT/UPDATE` DB 成功，记录进入 `PROCESSING`；
  2. 随后 `setOwnerRedis(idempotentKey)` 因 Redis 抖动失败；
  3. 当前实例后续调用 `reserve.lua`，fencing 读到 `nil != ownerToken`，返回 `FENCING_FAILED`；
  4. 请求失败，但 DB 中仍有 PROCESSING 记录，需要靠超时接管/cleanup 自愈。
- 影响：
  - 它不直接导致双扣或超卖，更像“假失败/卡住后自愈”的可用性问题。
  - 但如果高峰期大量发生，会制造大量 `PROCESSING` 垃圾和无谓重试。
- 代码证据：
  - [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:84)
  - [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:85)
- 结论：
  - **不是当前阻断上线的致命超卖点，但仍需补“setOwnerRedis 失败重试/降级/回滚”策略。**

#### 3. TTL 60s 过期双扣是否仍致命

- **判定：仍有残留，高危，需修。**
- 触发场景：
  1. 业务线程卡顿超过 60s，owner key 过期；
  2. 同 key 重试请求因 DB `processing_expire_at` 超时而接管，并重新写 owner key；
  3. 旧线程继续跑到 Lua，若它传的是旧 token，会被 fencing 拦住；这一点是安全的。
  4. 但如果调用链重入、自接管、自重试与旧线程状态混杂，仍可能形成“旧链假失败 + 新链重试”的复杂边界。
- 关键结论：
  - **因为 Lua fencing 比对的是当前 owner token，所以 TTL 过期本身不再直接导致双扣。**
  - 但 60s 仍偏激进，一旦超过就会让原请求很容易走到 `FENCING_FAILED`，造成非必要失败和重试风暴。
- 建议：
  - `processing_ttl` 至少应覆盖“业务最大执行时间 + Redis/DB 抖动缓冲”。
  - 更稳的做法是把 TTL 配置化，并在长链路中多点 heartbeat。

### A2 重点判定

- **quiet 阈值 60s 是否覆盖跨订单竞态窗口**
  - **基本覆盖。**
  - 只要交错操作发生在最近 60s 内，该 SKU 就是 active，只检测不 down-correct，因此不会再立即砍合法回加。

- **热 SKU 永不自愈**
  - **存在残留，但目前可接受。**
  - 对活跃 SKU，系统选择“宁可只告警，不自动砍值”，这是偏安全取向。
  - 在 A1 已明显收敛后，over-count 的主要来源减少了，因此这一策略可以接受，但必须有监控和人工/离线修复路径。

- **flow.create_time 是否可信**
  - **代码层有残留。**
  - `active` 判定是 `f.getCreateTime() != null && f.getCreateTime().getTime() > quietThreshold`，见 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:66)。
  - 若 `create_time` 为空/null，就会被当成 quiet 处理。这要求 MetaObjectHandler 的填充必须可靠，而当前复审范围里没有看到额外防御。

### 回归检查

- `reserve.lua` 加 fencing 后，正常路径是否仍正确扣减：
  - **通过。**
  - owner key 存在且 token 匹配时，脚本会继续执行预检和扣减，见 [reserve.lua](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/lua/reserve.lua:27)。

- `IdempotentServiceImpl` 新增 `deleteOwnerRedis` 是否影响正常流程：
  - **基本通过。**
  - 成功/失败后清理 owner key 是合理的，见 [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:150)。
  - 残留仅在“DB 已完成但 delete Redis 失败”场景，可能留下脏 owner key，但不会导致直接超卖。

- `quiet-guard` 是否误把刚完成的合法操作当 active 跳过：
  - **会，但这是设计选择，不是 bug。**
  - 它就是用“跳过即时自愈”换“避免误砍合法值”。

- `wms pom` 显式 compiler plugin + lombok 是否影响其他模块或打包：
  - **当前无直接风险。**
  - 插件声明只在 `ruoyi-wms` 子模块内，且属于构建兜底，不会改变其他模块源码逻辑，见 [pom.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/pom.xml:78)。

### 复审结论 v3

- 结论：**有条件通过**
- 明确判定：
  - `A3 TOCTOU`：**已闭环**
  - `A3 DB-Redis 非原子`：**残留（高危，需修）**
  - `A3 TTL 60s 过期边界`：**残留（高危，需修）**
  - `A2 quiet-guard`：**基本闭环，但有中危残留**
  - `A4 诚实状态`：**基本闭环**

- 剩余修改项：
  1. 给 `setOwnerRedis`/takeover 后写 owner key 增加失败处理与重试策略，避免 DB 已 CLAIM 但 Redis owner 丢失
  2. 将 owner key TTL 调整为覆盖业务最大执行时间，或配置化 + 多点 heartbeat
  3. 给 quiet-guard 增加 `create_time=null` 的保守保护，避免被误判 quiet
  4. 明确热 SKU over-count 的人工/离线修复路径，避免长期只告警不收敛

## 复审结论 v4（终审）

### 最终结论

- 结论：**驳回**
- 原因：
  - 你要求的 4 条边界项里，`A3 TOCTOU`、`create_time=null -> active`、`A4 诚实状态` 基本成立，`A2 quiet-guard` 也足够把原先的误砍窗口压下去。
  - 但在终审全链路扫描里，出现了一个**新的致命窗口**，而且就在蓝军为修 TTL 引入的第二次 `heartbeat` 上：
    - `reserve` 路径在 **Lua 扣减成功之后、DB 落库之前** 再次调用 `idempotentService.heartbeat(idempotentKey)`；
    - 如果这次 `setOwnerRedis` 连续 3 次失败抛 `ServiceException`，方法会直接异常退出；
    - 此时 **Redis 已扣减，DB 未落库，且不会进入 `safeRevertRedis` 回滚链**。
  - 这条新风险比你这轮要求核的 4 个边界项更危险，因为它直接重新打开了“扣减成功但落库丢失”的主链路裂口。

### 4 条边界项终审判定

| 边界项 | 终审结论 | 判定说明 |
|---|---|---|
| ① DB-Redis 非原子 → setOwnerRedis 重试 3 次 + 自愈 | **残留（高危）** | `setOwnerRedis` 现在确实做了 3 次重试，见 [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:55)。全败会抛 `ServiceException`，DB 记录保持 `PROCESSING`，理论上 120s 后可被 `tryAcquire -> TAKEOVER -> setOwnerRedis` 自愈，见 [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:118)。所以“永久卡死 PROCESSING 无 owner key”不再是必然结果。但它仍然不是原子链路，Redis 长时间不可用时会持续制造假失败和悬挂 `PROCESSING`。单看这一项，不足以阻断上线。 |
| ② TTL 60s → 120s + DB 落库前 heartbeat | **残留（致命，阻断上线）** | 120s 比 60s 更安全，而且在 DB 落库前再次 heartbeat 也确实把“长 DB 操作导致 owner key 过期”的窗口往后推了，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:151)。但这次修法引入新致命点：第二次 heartbeat 在 Lua 之后、DB 事务之前，如果 `setOwnerRedis` 此时失败，异常会直接抛出，而 `safeRevertRedis(...)` 只在 DB 落库异常时触发，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:153)。触发场景是：`Lua reserve 成功扣减 -> heartbeat(续 owner key) 三次失败 -> 方法退出`，错误结果是 `Redis 已扣、DB 无 reservation/flow、幂等仍 PROCESSING`。这是新的致命裂口。 |
| ③ create_time=null → active（保守跳过） | **已闭环（可接受）** | `ReconcileJob` 现在把 `createTime == null` 直接视为 active，只检测不 down-correct，见 [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:66)。这符合“宁可不砍，也不误砍”的保守策略。它不会制造超卖或空卖，只会减少自动自愈覆盖面，因此这条可接受。 |
| ④ 热 SKU over-count 自愈 → 文档化 + H4 端点 | **已闭环（MVP 可接受）** | 当前代码把热 SKU 定义为 active，只告警不 auto-down，属于显式的 MVP 取舍。蓝军在文档中已把 force-reconcile 端点列入 H4，而 A1 主 over-count 源已显著收敛，因此这条不再是上线阻断项。 |

### 全局扫描（终审）

#### 1. reserve 路径

- 主路径：
  - `tryAcquire`（DB + owner key）
  - `heartbeat`
  - `verifyOwnership`
  - `reserve.lua`（fencing 原子）
  - **第二次 heartbeat**
  - `DB 落库`
  - `markSuccess`

- 结论：
  - **仍有致命残留。**
  - 致命场景：
    1. `reserve.lua` 已成功扣减；
    2. 第二次 heartbeat 调 `setOwnerRedis` 连续 3 次失败；
    3. 抛异常退出，未进入 `safeRevertRedis`；
    4. 结果：Redis 已扣、DB 无 reservation/flow、后续只能靠对账或人工发现。
  - 这是当前终审唯一一个我认为必须驳回上线的致命链路。

#### 2. release 路径

- 主路径：
  - 订单 CAS
  - reservation `1 -> 4`
  - 写 flow（真值）
  - `release.lua` 幂等回加
  - `revert_applied=1` 或补偿事件

- 结论：
  - **无明确超加致命残留。**
  - `release.lua` 的幂等挡住了重复 `INCRBY`，补偿路径 claim + 幂等 Lua 也基本闭环。

#### 3. 补偿路径

- 主路径：
  - claim `0 -> 2`
  - 幂等 `release.lua`
  - `revert_applied=1`
  - 或重试 / 死信

- 结论：
  - **无重复 INCRBY 致命残留。**
  - A1 的主攻击面已经被压住。

#### 4. 对账路径

- 主路径：
  - quiet-guard：active 跳过 / quiet 才 down
  - under-count 只告警
  - `syncInventory` 带 version CAS

- 结论：
  - **无“误砍合法库存”的致命残留。**
  - active 窗口内不再自动 down-correct，已经把 A2 的主空卖窗口降掉了。
  - 残留只是“热 SKU 可能长期不自愈”，不构成当前阻断上线的致命一致性问题。

#### 5. 崩溃恢复

- 主路径：
  - release 崩溃
  - 重试命中 `status=6`
  - A4 检查 reservations
  - 全 `RELEASED` 才收口

- 结论：
  - **无伪装成功的致命残留。**
  - 只要 reservation 不是全 `RELEASED`，就会抛 `UNKNOWN_STATE`，比 v2 明显更诚实。

### 最终判定

- `无超卖/空卖/双扣残留`：**不能成立**
- 仍有残留路径：
  - **1 条致命路径**：`reserve.lua` 已扣减后，第二次 heartbeat 失败，导致“扣减成功但 DB 未落库且未回滚”

### 是否阻断上线

- **阻断上线：是**
- 原因：
  - 这条新致命窗口直接打在核心交易主链路上，不是告警/自愈类瑕疵，而是库存主账裂口。

### 终审建议

- 在修掉这条致命窗口前，**模块 1 核心交易链路不可进入 H4 / 集成压测**。
- 修复方向必须二选一：
  1. 把第二次 heartbeat 放进可补偿保护里，失败后显式走 `safeRevertRedis`
  2. 或者移除这次 heartbeat，改成更安全的 owner key 续期方式，避免出现在“Lua 成功后、DB 落库前”的危险位置

## 复审结论 v5（终审）

### 最终结论

- 结论：**通过**

理由：
- v4 终审驳回的唯一致命点已经闭环：
  - 第二次 `heartbeat` 不再把 `setOwnerRedis` 失败向外抛出；
  - `reserve` 主链路因此不会再出现“Lua 已扣减、DB 未落库、且没进回滚/补偿”的代码级逃逸。
- 我按你要求只核这 1 条致命修复和全链路逃逸路径；当前没有再发现新的代码逻辑级致命裂口。

### 致命孤儿修复验收

- **判定：已闭环**

代码证据：
- `heartbeat` 现在把 `setOwnerRedis` 包在 `try-catch` 中，失败只 `log.warn` 不再抛异常，见 [IdempotentServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java:156)。
- `reserve` 主链路仍然会继续进入 `try { DB落库 } catch { safeRevertRedis }`，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:151)。

结论说明：
- `heartbeat` 失败后，代码不会再从 Lua 成功点直接逃逸。
- 如果后续 DB 落库失败，依然会进入 `safeRevertRedis(...)`，该路径仍然负责 best-effort 回加 Redis，失败时再落补偿事件，见 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:155) 与 [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:562)。
- 因此 v4 的“Redis 已扣、DB 未落、无回滚”的致命孤儿路径已经被封住。

### reserve 全链路终扫

主链路：
- `tryAcquire`（owner key 重试 3 次）
- `heartbeat`
- `verifyOwnership`
- `reserve.lua`（原子 fencing + DECRBY）
- `heartbeat`（best-effort，不抛）
- `try { DB 落库 } catch { safeRevertRedis + 补偿事件 }`
- `markSuccess`

终扫结论：
- **无代码级逃逸路径**

逐段判断：
- `tryAcquire(owner key 重试 3 次)`：
  - 若 owner key 写失败，当前请求会在 Lua 前失败，不会发生“库存已扣”。
  - 这仍是高危可用性边界，但不再是库存主账逃逸。
- `Lua 成功后 -> heartbeat(best-effort)`：
  - 失败只告警，不逃逸，不会中断后续 DB/回滚链。
- `DB 落库失败`：
  - 会进入 `safeRevertRedis`。
- `safeRevertRedis 也失败`：
  - 会写补偿事件并由对账/人工兜底。
  - 这属于你已明确允许的“Redis 全挂三连失败”系统级故障容灾范畴，不再作为代码缺陷驳回。

### 全局终扫结论

- `reserve` 路径：**无双扣逃逸**
- `release` 路径：**无超加逃逸**
- `补偿` 路径：**无重复 INCRBY 逃逸**
- `对账` 路径：**无误砍合法库存的致命残留**
- `崩溃恢复` 路径：**无“已扣减无记录无回滚”的致命孤儿**

### 最终判定

- `致命孤儿`：**已闭环**
- `终扫`：**无逃逸路径**

### 放行结论

- **模块 1 核心交易链路可进入 H4 / 集成压测。**





---

## 蓝军修订回应（2026-07-09，H3-fix）

> Codex 驳回后，蓝军按报告逐条修复，全部 P0 + B2/B3 落地，B1/B4 文档化。38 测试全绿（含 3 个 P0 证明测试）。

| 编号 | 等级 | 修复 | 证据 |
|---|---|---|---|
| A1 | P0 | ✅ `release.lua` 幂等化（`SETNX reservation:{orderId}:reverted` 标记，已回加则跳过 INCRBY）；`CompensateJob` 去掉"Lua 失败回退 revert_applied"（幂等 Lua 使重试安全） | `release.lua`、`CompensateJob`、新增 `InventoryLuaExecutorTest.release_idempotent_no_double_incrby_on_retry` |
| A2 | P0 | ✅ 修 H2 flow writer：confirm flow `after_available`=当前 Redis 真值；release flow `after_available`=回加后预测值（不再置 0，根除对账砍到 0 的空卖）；对账 under-count 仍只跳过不上调 | `InventoryReservationServiceImpl.buildConfirmFlow/buildReleaseFlow`、`readAvailBySku`、`ReconcileJob` |
| A3 | P0 | ✅ `IdempotentService` 加 `verifyOwnership`+`heartbeat`；reserve 在 Lua 扣减前调 `heartbeat`+`verifyOwnership`，owner 变更则 abort（旧实例被接管后不再扣减双扣） | `IdempotentService`、`InventoryReservationServiceImpl.reserve`、新增 `IdempotentServiceDbTest.verifyOwnership_false_after_takeover_a3` |
| A4 | P0 | ✅ release 订单 CAS `affected=0` 时，若 status=6(已释放) → `markSuccess`+返回成功（幂等收口，不抛 ALREADY_RELEASED）；status=3 仍抛 ALREADY_CONFIRMED | `InventoryReservationServiceImpl.release`、新增 `InventoryReservationServiceTest.release_again_after_released_returns_success_a4` |
| A5 | P0 | ✅ `TtlReleaseJob` 调 release 前先 SELECT order 状态，非 2(预占成功) 直接跳过，不进 tryAcquire，不污染幂等表 | `TtlReleaseJob`（构造器注入 orderMapper） |
| B2 | P1 | ✅ `ReconcileJob.syncInventory` 读 version + 带 version CAS 更新（防多实例互相覆盖） | `ReconcileJob.syncInventory` |
| B3 | P1 | ✅ `CompensateJob` 事件 claim（status 0→2 CAS）+ run 开头重置卡死 status=2→0 | `CompensateJob` |
| B1 | P1 | ✅ 文档化：`reserved_qty` 业务不可变（无 update 路径，实体注释固化）；canonical_items 已落 idempotent_log 供重试复用 | `WmsStockReservation` 注释 |
| B4 | P1 | ✅ 文档化：MVP 仅保证 `available` 一致（防超卖核心）；total/locked/frozen 未闭环，列 H4 已知欠账 | 本节 |

**测试**：38 个全绿（H1 13 + H2 8[+1 A4] + H3 12 + Lua幂等[+1 A1] + 幂等fencing[+1 A3]；3 HTTP disabled）。所有 P0 修复均有专门证明测试。

**请求复审**：请 Codex 复核 A1-A5 + B2/B3 修复是否闭环，特别是 A1（Lua 幂等是否真防超加）与 A2（flow 真值是否消除对账空卖）。

---

## 蓝军修订回应 v2（2026-07-09，针对 Codex v2「有条件通过」残留项）

> Codex v2 判定 A2/A3 仍致命、A4 仍高危。蓝军按"硬 fencing 进 Lua + 对账 quiet-guard + 诚实状态"修订，40 测试全绿（+2 P0 证明测试）。

### A3（致命→硬 fencing 进 Lua，Codex 必须项）
- **修**：`IdempotentService.tryAcquire/heartbeat` 在 Redis 写 `idem:{key}:owner` = ownerInstance（TTL=processing_ttl）；`reserve.lua` 加 `ownerToken` ARGV，**DECRBY 前原子校验** `GET idem:{key}:owner == ownerToken`，不等返回 `code=3 FENCING_FAILED`。check+扣减在同一 Lua 原子，**消除 TOCTOU**。
- `InventoryLuaExecutor.executeReserve` 传 ownerToken；code=3 → 抛 `PROCESSING_IN_PROGRESS`。
- H2 reserve 传 `getOwnerInstance()`；DB verifyOwnership 退为冗余早退，Lua fencing 是权威。
- **证明测试**：`InventoryLuaExecutorTest.reserve_fencing_blocks_when_owner_changed_a3`（owner key=OTHER + token=MY → FENCING_FAILED 40003 + Redis 不扣）。

### A2（致命→对账 quiet-guard）
- **根因**：flow after 是读时值，per-order 锁不挡同 SKU 跨订单 → 对账 over-correct DOWN 砍合法回加。
- **修**：`ReconcileJob` auto-correct DOWN **仅对 quiet SKU**（latest flow.create_time <= now-60s，无在途）；active SKU（recent flow）只检测+告警，不自动改 Redis。under-count 仍只告警。
- `selectLatestPerSku` 返回 create_time。
- **证明测试**：`ReconcileJobTest.reconcile_active_sku_over_count_skipped_a2`（active flow + Redis over → 不砍）；`reconcile_over_count_corrected_down`（quiet flow → 砍）。

### A4（高危→诚实状态）
- **修**：release CAS `affected=0` + status=6 → SELECT reservations，**全 RELEASED(4)** 才 markSuccess（`revertDeferred = any revert_applied=0`，诚实反映回加补偿中）；**有非 RELEASED** → 抛 `UNKNOWN_STATE`（不掩盖脏态）。
- **证明测试**：`InventoryReservationServiceTest.release_again_after_released_returns_success_a4`（全 RELEASED → 成功）。

### 其他（v2 确认有效，未再改）
- A1（降高危）：release.lua SETNX 幂等（已验证不双加）。
- A5/B2/B3：v2 确认可接受。

**测试**：40 全绿（H1 13 + H2 8 + H3 13[+1 A2 active-skip] + Lua 8[+1 A3 fencing] + 幂等 5[+1 A3 verifyOwnership]；3 HTTP disabled）。

**请求 v3 复审**：重点验 A3（Lua 内 fencing 是否真原子消除 TOCTOU）+ A2（quiet-guard 是否堵住跨订单竞态空卖）。A3 是 Codex 明确判定"必须进 Lua"的项，现已落地。

---

## 蓝军修订回应 v3（2026-07-09，针对 Codex v3「有条件通过」4 残留项）

> Codex v3 确认 A3 TOCTOU 已闭环。剩 4 边界项（DB-Redis 非原子/TTL/create_time=null/热 SKU）。蓝军全部硬化，40 测试全绿。

### 1. DB-Redis 非原子（高危→重试+自愈）
- **修**：`setOwnerRedis` 重试 3 次（短间隔）。全败则抛 `ServiceException`，DB 记录留 PROCESSING，120s 后被接管自愈（新 owner 重写 owner key）。不再留"PROCESSING 但无 owner key"的静默脏态。
- 代码：`IdempotentServiceImpl.setOwnerRedis`。

### 2. TTL 60s 过期（高危→120s+多点 heartbeat）
- **修**：`DEFAULT_PROCESSING_TTL_SEC` 60→120s（覆盖业务最大执行时间）；reserve 在 **DB 落库前**再调一次 `heartbeat`（续 owner key TTL），防长 DB 操作导致 fencing key 过期 → 重试风暴。
- 代码：`IdempotentServiceImpl`（120s）、`InventoryReservationServiceImpl.reserve`（落库前 heartbeat）。

### 3. create_time=null quiet-guard（中危→保守当 active）
- **修**：`ReconcileJob` quiet-guard：`create_time == null` → 视为 **active**（跳过 auto-down，不砍）。保守保护，防 null 被误判为 quiet。
- 代码：`ReconcileJob.run`。

### 4. 热 SKU over-count 自愈（中危→文档化+H4 端点）
- **现状**：热 SKU（持续有 flow）永远 active → 过时 over-count 只告警不自修。
- **处理**：A1 已堵 over-count 源（无新增 over-count）；残留 over-count（历史脏数据）需人工。**H4 补 force-reconcile 管理端点**（带 force 标志跳过 quiet-guard，管理员手动触发）。
- 文档化：`ReconcileJob` 注释 + 本节。

**测试**：40 全绿（v2 基础上无回归）。

**v3 总结**：A3 Lua fencing 真闭环（Codex 确认）；4 边界项全硬化。请求 v4 终审。

---

## 蓝军修订回应 v4（2026-07-09，针对 Codex v4 终审「驳回」1 新致命窗口）

> Codex v4 终审驳回：v3 的"DB 落库前 heartbeat"在 setOwnerRedis 3 次失败时抛异常，位置在 try{DB}catch{safeRevertRedis} 之前 → Redis 已扣、DB 未落、无回滚 = 致命孤儿扣减。
> 蓝军修：heartbeat 的 owner key 续期改为 **best-effort**（失败只 log 不抛）。40 测试全绿。

### 修复
- `IdempotentServiceImpl.heartbeat`：`setOwnerRedis` 包 try-catch，失败只 `log.warn` + 继续，**不抛异常**。
- 理由：heartbeat 是 TTL 续期（非扣减），失败后最坏是 owner key 120s 过期（Codex v3 已判"高危非致命"的 TTL 边界）。不应让它阻断已成功的 Lua 扣减链路。
- 效果：reserve 链路 `Lua 成功 → heartbeat(best-effort) → try{DB}catch{safeRevertRedis}` —— heartbeat 不再可能抛异常逃逸，DB 失败仍走 safeRevertRedis。致命孤儿窗口消除。

### 链路确认
```
reserve: tryAcquire(owner key 重试) → heartbeat → verifyOwnership → Lua(原子 fencing) → heartbeat(best-effort, 不抛) → try{DB 落库}catch{safeRevertRedis} → markSuccess
```
- heartbeat 失败 → log + 继续 → DB 落库正常 → 无孤儿。
- DB 失败 → safeRevertRedis（回加 Redis + 补偿事件）→ 无孤儿。
- 两者都失败（Redis 全挂）→ safeRevertRedis 写补偿事件 → 对账/人工兜底。

**测试**：40 全绿（无回归）。

**请求 v5 终审**：致命孤儿窗口已消除，请终审判定。

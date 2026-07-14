# T1-2-H4 红军审查报告

> 审查对象：`RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`
>  
> 审查范围：H4 新增 `WmsReconcileController` / `WmsProtectiveModeController` / `InventoryProtectiveMode` / `WmsDiffOrderServiceImpl` / `WmsDiffOrderController`
>  
> 对照基准：T0-2 v2.0 §6(R4) §7(R6) + 模块 1 v5 终审通过基线

## 审查结论

- 结论：**驳回**
- 致命漏洞：2 个
- 高危漏洞：4 个
- 总体判断：H4 没有重新打开 H1-H3 已封住的双扣主裂口，但新增了 **force-reconcile 误修库存** 和 **R6 restock 永久 under-count** 两条真实一致性逃逸路径，当前不能进 H4 联调或压测。

## 致命漏洞清单

| 编号 | 攻击点 | 漏洞描述 | 严重程度 | 修复建议 |
|---|---|---|---|---|
| C1 | Force-Reconcile 误用过时 flow 真值 | `WmsReconcileController.force()` 直接取“最新一条 flow.after_available”作为 expected，然后立刻 `bucket.set(expected)`，完全绕过 quiet-guard 和在途判断；管理员如果在 release/restock flow 未完全落稳、或选中了过时 flow，会把合法 Redis 可售量直接砍掉。代码位置：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:39)。 | 致命 | `force` 必须改成“两阶段确认”接口：先 `preview` 返回 latest flow、Redis 当前值、最近 N 秒 flow 活跃度、影响提示；再由管理员携带 `flowId/version/confirmToken` 执行。执行时还要校验“当前最新 flow 仍等于 preview 的 flowId”，否则拒绝落地。 |
| C2 | R6 restock 不回 Redis，且对账永不上调 | `processRestock()` 只写 diff flow，不写 Redis，也不写 `wms_inventory.available`；而 `ReconcileJob` 对 `actual < expected` 明确只告警不上调。结果是 restock 完成后会长期停留在“flow 说有货，Redis 说没货”的 under-count，后续预占永远按旧 Redis 拒单。代码位置：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:75), [ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:87)。这不是“保守少卖”那么简单，而是 **R6 闭环根本完成不了**。 | 致命 | 二选一，但必须落地：1. `RESTOCK_DONE` 同步走受控回加链路，把 Redis 和 `wms_inventory` 一起补齐；2. 单独为 R6 restock 引入白名单型 up-correct，对账只对带 `diff_no`/`RESTOCK_DONE` 的已完成补货流执行安全上调。当前“只写 flow 等对账”在现实现里不成立。 |

## 高危漏洞清单

| 编号 | 攻击点 | 漏洞描述 | 严重程度 | 修复建议 |
|---|---|---|---|---|
| H1 | Force-Reconcile 多维库存口径错误 | Redis key 只有 `stock:sku:{skuId}`，但 `force()` 的 expected 来自 `skuId + warehouseId + ownerId + goodsStatus` 过滤后的某一条 flow；这会把某个 owner/仓/货态分桶的 expected 写进“全 SKU 单桶 Redis”。如果同 SKU 多货主或多货态并存，会直接串桶误修。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:40), [InventoryKeys.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/common/utils/InventoryKeys.java:20), [WmsInventoryFlowMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsInventoryFlowMapper.xml:13)。 | 高危 | 先统一 H1-H4 的库存桶口径。要么 Redis key 设计升维，要么 force/reconcile 明确只允许“单 SKU 单库存桶”模式并做工程校验，禁止多维数据混用。 |
| H2 | Force-Reconcile Redis/DB 半成功 | `force()` 先 `bucket.set(expected)`，再 best-effort CAS 更新 `wms_inventory`，但不检查 update affected 行数。并发 force 或同时有对账更新时，Redis 可能已经被改，DB 因 version 失配没改成功，形成新的 Redis/DB 割裂。代码位置：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:64)。 | 高危 | 至少返回并校验 CAS affected；若 DB CAS 失败，应拒绝本次 force 成功态，并补写审计日志。更稳妥的是先 claim 管理锁，再按“DB 版本确认成功 -> 写 Redis -> 记录审计 flow”顺序执行。 |
| H3 | 差异单读取错误库存桶 | `readCurrentAvailable()` 只按 `skuId` 查 `wms_inventory`，完全丢掉 `warehouseId/ownerId/goodsStatus`，在同 SKU 多维库存并存时，loss/restock flow 的 `before_available/after_available` 会写错桶，后续对账判断也被污染。代码位置：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:113)。 | 高危 | `readCurrentAvailable()` 必须按差异单完整维度查询，与 flow / inventory / reservation 口径保持一致。 |
| H4 | 差异单创建缺少幂等与数量边界 | `reportShortPick()` 没有限制 `shortageQty > 0 && shortageQty <= reservedQty`，也没有防重复上报。对同一 `reservationId` 可反复建多张 diff 单，后续 `loss/restock` 会重复吃同一缺口。代码位置：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:28)。 | 高危 | 增加业务约束：同一 reservation 同时只允许一张未终态 diff 单；`shortageQty` 必须校验正数且不超过 `reservedQty`；必要时补唯一索引或幂等键。 |

## 三项新增逐条审查

### 1. Force-Reconcile 端点

- **判定：残留，等级 P0**
- `force()` 的核心问题不是“手工接口所以可以粗暴”，而是它直接把“当前管理员看到的 flow”当作真值写回 Redis，没有任何二次确认、没有在途检测、没有审计 flow，属于高危误操作放大器。
- `wms_inventory` 的 version CAS 不是完全无效，但这里只是半套。它没有保护 Redis 写入前后的原子性，也没有对 CAS 失败做回滚或失败返回。
- 并发 `force` 同 SKU 时会出现“最后一次 Redis 覆盖，前一次 DB CAS 失败但接口仍返回 corrected=true”的混乱结果。

### 2. R4 脑裂保护模式

- **判定：有条件通过**
- 已在执行中的 reserve 不会受影响，这点是对的。`executeReserve()` 只在 Lua 前检查 `protectiveMode.isEnabled()`，不会打断已跑完 Lua 的旧请求。证据：[InventoryLuaExecutor.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/redis/InventoryLuaExecutor.java:81)。
- `protectiveMode == null` 会直接跳过保护，这是明显的绕过口。当前代码注释写明“tests pass null”，而生产构造器依赖 Spring 注入；如果未来 bean 误删、条件装配错配或测试配置泄漏到运行时，保护模式会静默失效。证据：[InventoryLuaExecutor.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/redis/InventoryLuaExecutor.java:45)。
- 保护标记存 Redis 本身是可接受的 MVP 取舍。因为它的目标只是“脑裂时拒绝新预占”，不是做强一致仲裁；Redis 全挂/严重脑裂属于系统级故障，不构成这轮代码驳回点。
- 1h TTL 也可接受，但建议补 `/status` 返回剩余 TTL，避免管理员误判“还在保护/已经放开”。

### 3. R6 差异单流转

- **判定：残留，等级 P0**
- `loss flow` 的 `available before/after = 当前值` 是正确的，至少没有重犯 v1 “after=0 导致对账砍空”的老错误。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:61)。
- `restock flow` 的 before/after 语义本身也对，但它只停留在 flow 层，没有把补货后的可售量传播到 Redis / `wms_inventory`，和现有对账策略组合后变成永久性 under-count。
- 差异单状态机用 `0->1->3`、`0->2->4` 两段 CAS，事务只包 DB，不含 Redis/MQ，**这点与 C2 是合规的**。但它缺少“步骤 2 update 失败”的显式处理，当前如果第二次 update 因并发或脏数据失败，事务虽然会因后续无判断而提交，可能留下 `status=1/2` 中间态。

## 回归检查

- `InventoryProtectiveMode` 注入到 `InventoryLuaExecutor` 后，对 H1-H3 主链路本身没有新双扣/超加副作用；风险主要在于 `null` 时静默绕过，而不是误伤已有 release/compensate 链路。
- `WmsReconcileController` 直接用 `RedissonClient` 操作 Redis，属于管理端点可以接受，但它已经绕开了 H1-H3 对 Lua/flow/补偿的一致性约束，所以必须单独加更硬的管理防护，不能因为“非热路径”放松。
- `WmsDiffOrderServiceImpl` 使用 `@Transactional` 只包 DB，**不违反 C2**。

## 全局扫

- H4 **没有**重新打开模块 1 主链路的“超卖/双扣”老裂口。
- H4 **新增了新的空卖/误修路径**：
  - `R6 restock` 完成后 Redis 不上调，形成长期空卖。
  - `force-reconcile` 可把过时或串桶 expected 直接写进 Redis，形成误修库存。
- 所以本轮应判定为：**H4 引入了新的库存一致性逃逸路径，必须修复后再复审。**

## 测试覆盖审查

- 当前仓内未发现 H4 对应的新增测试类或测试用例。
- 现有检索结果只覆盖了 H1-H3 相关测试，H4 的 `force-reconcile / protective-mode controller / diff order service` 没有同名测试证据。证据：`rg` 仅命中生产代码，未命中相应测试类。
- 因此“40 测试全绿”不能作为 H4 安全性证明，只能说明 H1-H3 存量回归未坏。

## 修复优先级建议

1. **P0**
   `R6 restock` 必须补齐 Redis/`wms_inventory` 一致性闭环，或者提供受控上调路径，否则差异单补货永远不能恢复可售库存。
2. **P0**
   `force-reconcile` 改成 preview + confirmToken 两阶段，并绑定最新 `flowId/version`，禁止单次盲改。
3. **P1**
   修复 `readCurrentAvailable()` 的多维口径，只按完整库存桶查询。
4. **P1**
   给差异单增加 `shortageQty` 边界与未终态唯一约束。
5. **P2**
   保护模式补 TTL 可见性、告警和非 null 启动自检。

## 最终建议

- 当前结论：**驳回**
- 阻断原因：
  - `force-reconcile` 仍可误砍合法库存。
  - `R6 restock` 设计在现代码里闭不了环，会制造永久性空卖。
- 在修掉上述 P0 后，再进入下一轮 H4 复审更合适。

## H4-fix 复审结论

### 结论

- 结论：**驳回**
- 本轮关闭情况：
  - C1 主问题“preview 后 flow 过时误砍”已基本堵住。
  - C2 “restock 永久 under-count”已不再是原问题形态。
- 本轮新结论：
  - `processRestock()` 现在把 Redis 包进 `@Transactional`，不仅**违反 C2 铁律**，还留下了“Redis 已改、DB 回滚”的新一致性逃逸口。
  - H1 多维口径串桶仍未真正解决，因为 Redis key 仍是 `stock:sku:{skuId}` 单桶。
  - H2/H4 还各留了一个并发残口。

### 六条修复逐条验真

#### 1. C1（P0，preview + flowId 校验）

- **判定：已闭环**
- `preview -> force` 之间的 `flowId` 重验是真生效的。`force()` 执行前重新查最新 flow，并要求 `latest.id == flowId`，能挡住“管理员按旧 preview 误砍”的主路径。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:71)。
- `DB CAS 先成功 -> Redis 后改` 也比旧版安全，至少 `DB CAS` 失败时不会先动 Redis。
- 并发 `force` 同 SKU 时，后来的调用如果碰到 `version` 已变会失败返回，不会双成功互相覆盖 DB。

#### 2. C2（P0，restock 同步回 Redis + wms_inventory）

- **判定：残留，等级 P0**
- 优点：`processRestock()` 现在确实会把 Redis available 加上缺口，不再是“flow 写了但 Redis 永远不上去”的永久 under-count。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:104)。
- 致命残留 1：它把 `bucket.set(after)` 放在 `@Transactional` 方法里。若 Redis 已成功写成 `after`，后面的 `inventoryMapper.update(...)` 或 `diffOrderMapper.update(...)` 抛异常，DB 事务会回滚，但 Redis 不会回滚，直接形成“Redis 已补货、DB/flow 未完成”的新裂口。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:96)。
- 致命残留 2：`before = bucket.get()`、`after = before + shortageQty`、`bucket.set(after)` 不是原子操作；两个 restock 同 SKU 并发时，可能都读到 `10`，最后都写回 `12`，丢掉一次补货。若同时有 reserve/release 在动同 SKU，也会被这个 `set` 直接覆盖。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:105)。

#### 3. H1（P1，多维口径统一）

- **判定：残留，等级 P1**
- `readCurrentAvailable(diff)` 已按 `skuId + warehouseId + ownerId + goodsStatus` 查 `wms_inventory`，这部分闭环了。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:158)。
- 但 `force()` 写 Redis 仍然只写 `stock:sku:{skuId}` 单桶。只要同 SKU 存在多货主/多货态/多仓并行，这个桶还是会把某个分桶 expected 写进全局单桶 Redis，串桶问题没有从根上消失。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:45)。
- 所以 H1 不是“完全已修”，只是 DB/flow 查询口径收敛了一半，Redis 口径仍落后。

#### 4. H2（P1，DB CAS 先，Redis 后）

- **判定：残留，等级 P1**
- `DB CAS 失败不改 Redis` 这半边已经成立。
- 但另一半没兜住：`DB CAS` 成功后如果 `bucket.set(expected)` 失败，代码没有补偿、没有回滚、没有返回失败。会留下“DB 已改、Redis 未改”的半成功态。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:97)。
- 这条不如旧版严重，但仍是管理修复链路上的一致性缺口。

#### 5. H3（P1，readCurrentAvailable 完整维度）

- **判定：已闭环**
- `readCurrentAvailable(WmsDiffOrder diff)` 已与 flow/inventory 口径一致，按 `skuId + warehouseId + ownerId + goodsStatus` 查询，不再是原来的纯 `skuId` 漏桶。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:160)。

#### 6. H4（P1，shortageQty 边界 + 幂等）

- **判定：残留，等级 P1**
- `shortageQty > 0 && <= reservedQty` 已补上，这部分有效。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:39)。
- 但“同 reservation 只允许一张未终态差异单”现在只是 `selectCount -> insert` 的应用层检查，没有唯一索引，也没有悲观/乐观并发保护。两个并发请求同时看到 `count=0`，仍可各自插入一张。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:47)。

### 对 C2 的明确判定：`@Transactional` 包 Redis

- **判定：必须修**
- 理由不是“我更偏保守”，而是这条已经从宪法问题落成了真实代码缺陷：
  - 宪法 C2 原文就是“严禁在 `@Transactional` 中包裹 RPC / MQ / Redis 外部交互”，并没有“管理操作可例外”的附注。
  - 当前 `processRestock()` 里 Redis 在事务中间执行，后续 DB 任一步失败都会导致**Redis 成功、DB 回滚**，这是实打实的一致性裂口，不是单纯风格问题。
- 所以这条不能按“非热路径可接受”放行，必须改为：
  - DB 事务与 Redis 外部交互解耦；
  - 或者 `TransactionTemplate` 只包 DB，Redis 放事务外并配套补偿/幂等；
  - 或者走与主链路一致的“先落 DB 意图，再受控更新 Redis”的补偿式闭环。

### 新引入缺陷

- `processRestock()` 的 `bucket.set(after)` 用的是覆盖写，不是 `INCRBY` 或受控 Lua，已经重新引入了跨线程丢更新问题。
- `force()` 和 `processRestock()` 这轮都没有看到对应新增测试。当前 `rg` 未命中 H4-fix 相关测试类，所以本轮不能用“测试绿”证明这 6 条修复已被回归覆盖。

### 最终结论

- **驳回**
- 阻断项：
  1. `processRestock()` 在 `@Transactional` 中执行 Redis，违反 C2 且留下 Redis/DB 半提交裂口。
  2. `processRestock()` 的 `get + set` 非原子，存在并发补货丢更新。
  3. H1 Redis 单桶串桶问题仍未根治。
- 非阻断但需尽快补：
  1. `force()` 的 Redis 失败补偿。
  2. 差异单并发上报唯一性。

## H4-fix2 复审结论

### 结论

- 结论：**驳回**
- 本轮 4 条修复里，`C2` 的事务边界、`H4` 的串行化、`H1` 的多桶拒绝都有明显进步；
- 但新增确认了一个更核心的新缺陷：**`force()` 不写 `wms_inventory_flow`，会被对账按旧 flow 真源撤销，force 语义本身不成立**。

### 4 条修复逐条验真

#### 1. C2（`@Transactional` 包 Redis → `TransactionTemplate`）

- **判定：基本闭环，但有非阻断残留**
- `processRestock()` 和 `processLoss()` 已去掉 `@Transactional`，DB 操作放进 `TransactionTemplate.executeWithoutResult(...)`，Redis `bucket.set(...)` 确实在事务外。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:123), [WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:156)。
- Redis 失败时也没有静默成功，而是明确 `log.error + throw new ServiceException("补货 DB 已完成, Redis 同步失败, 请用 force-reconcile 修正")`，这一点符合上轮要求。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:160)。
- “DB 提交后 Redis 失败 -> under-count -> 对账告警 -> force-reconcile” 这条降级链，在 **force 本身可靠** 的前提下是可接受的。
- `processLoss()` 现在不含 Redis，合规。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:88)。
- 残留：`processRestock()` 仍然是 `bucket.get() -> after = before + shortageQty -> bucket.set(after)`，没有 Lua/INCRBY/锁保护；如果和另一条 restock 或主交易链路同 SKU 并发，仍有丢更新风险。这条我本轮降为 **P1 残留**，不作为唯一阻断项。

#### 2. H1（多桶串桶 → 多桶校验拒绝）

- **判定：基本闭环，但依赖前置假设**
- `getLatestFlow()` 在未指定完整维度时，会先按 `skuId` 统计 `wms_inventory` 桶数，若 `>1` 直接拒绝，覆盖了 `preview()` 和 `force()` 两条调用路径，因为两者都走 `getLatestFlow()`。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:118)。
- 对单桶 SKU 不会误拦。
- 但这里等于把系统约束明确成了：**只有单桶 SKU 才允许使用当前 Redis 单桶模型进行 force/reconcile**。这个假设现在只在 `force/preview` 入口检查，没看到更早的系统级强约束。
- 结论：本轮从 H4 管理端点角度看，这条可接受；但项目层面仍应把“同 SKU 单 Redis 桶”写成前置约束，否则别的入口还会继续踩这条假设。

#### 3. H2（DB CAS 成功 Redis 失败 → 不静默）

- **判定：残留，等级 P0**
- 表面上，`force()` 的 Redis 失败不会再静默，因为 `bucket.set(...)` 没有 catch，异常会直接向上抛。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:106)。
- 但返回语义仍然不够：调用方只能看到框架异常，代码里没有显式说明“DB 已改、Redis 未改”。
- 更关键的是你指出的新增问题：**force 不写 flow，确实会被对账撤销，而且这是本轮致命点。**
  - `force()` 只改 `wms_inventory.available` 和 Redis，没有插入一条新的 `wms_inventory_flow`。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:87)。
  - `ReconcileJob` 仍然以“最新 flow.after_available”为真源。证据：[ReconcileJob.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java:49)。
  - 所以：
    - 若 force 成功改了 Redis/DB，但不写 flow，下一轮 quiet 对账会看到 `Redis != latest flow.after_available`，然后把 Redis 再改回旧 flow 值，直接**撤销 force**。
    - 若 DB 已改但 Redis set 失败，则 preview 继续拿旧 flow 作为 expected、旧 Redis 作为 actual，可能显示“无差异”，从而**把 DB 漂移完全藏起来**。
- **明确判定：force 必须写一条对账/人工修正 flow，否则 force 功能语义不成立。**

#### 4. H4（`selectCount -> insert` 并发 → Lock4j 串行化）

- **判定：已闭环**
- `reportShortPick()` 已加 `lockTemplate.lock("diff:" + reservationId, ...)`，锁 key 与主交易链路的 `reservation:{orderId}` 不同，不会形成同 key 冲突，也没看到嵌套拿两把锁的路径，因此当前不存在直接死锁证据。证据：[WmsDiffOrderServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/WmsDiffOrderServiceImpl.java:55), [InventoryReservationServiceImpl.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java:128)。
- 锁等待 30s、获取超时 3s 对管理操作也足够。
- 锁内做 `check + insert`，对单应用实例和共享 Redisson 锁场景已经足以把“双建差异单”窗口收口。

### 重点结论：H2 的 `force-flow` 问题

- **判定：必须写 flow，且当前不写属于致命缺陷**
- 原因：
  - 宪法 C4 和现有 H1-H3 基线都明确“对账以 flow 为真源”；
  - force 如果只修 Redis/DB，不修 flow，就等于创建了一个“被系统自己否定”的人工修正；
  - 结果不是“少一条审计日志”这么简单，而是：
    - force 成功后会被对账撤销；
    - force 半成功（DB 改了 Redis 没改）时，preview 可能完全看不出异常。
- 所以这条不是建议优化，而是**阻断上线项**。

### 最终结论

- **驳回**
- 主要阻断原因：
  1. `force()` 不写 `wms_inventory_flow`，会被对账撤销，且在 Redis 失败时掩盖 DB 漂移。
- 次要残留：
  1. `processRestock()` 的 Redis `get + set` 仍有并发丢更新风险。
  2. `force()` Redis 失败时缺少显式“DB 已改、Redis 未改”的错误语义。
- 如果蓝军补上一条 `force` 修正 flow，并保证其成为最新真源，这轮最核心的阻断项就能收掉。

---

## H4-fix2 蓝军修订回应（2026-07-10）

### C2 @Transactional 包 Redis → 改 TransactionTemplate
- **修**：`processRestock`/`processLoss` 去掉 `@Transactional`，改用 `TransactionTemplate` 包 DB 操作（flow+inventory CAS+diff CAS）；Redis `bucket.set` 在事务**外**（DB 提交后）。
- Redis 失败时：DB 已提交（flow/inventory/diff 都是 after 值），Redis 仍旧值 → under-count → 对账告警 → 管理员可 force-reconcile 修正。**不静默成功**，抛 `ServiceException` 提示。

### H1 多桶串桶 → 多桶校验拒绝
- **修**：`WmsReconcileController.getLatestFlow()` 中，若未指定 warehouseId/ownerId/goodsStatus 但该 SKU 有多个 wms_inventory 桶 → 拒绝并提示"必须指定完整维度"。

### H2 DB CAS 成功 Redis 失败 → 不静默
- **修**：force 中 DB CAS 先成功 → Redis `bucket.set` → 若 Redis 不可达抛 RuntimeException（不 catch 不吞）→ 全局异常处理返回 fail。调用方知道"DB 改了 Redis 没改"，可 force-reconcile 重试。

### H4 selectCount→insert 并发窗口 → Lock4j 串行化
- **修**：`reportShortPick` 加 `lockTemplate.lock("diff:" + reservationId)` 串行化 check+insert，彻底消除并发双建窗口。

**测试**：40 全绿（无回归）。

---

## H4-fix3 蓝军修订回应（2026-07-10）

### 唯一阻断项：force 不写 flow → 补写修正 flow

**修**：`WmsReconcileController.force()` 在 DB CAS 成功后、Redis 改之前，`flowMapper.insert()` 写一条 `FORCE-RECONCILE` 修正 flow：
- `bizNo="FORCE-RECONCILE"`
- `bizType="ADJUST"`，`operationType` = DECREASE/INCREASE（按 actual vs expected 方向）
- `beforeAvailableQty=actual`，`afterAvailableQty=expected`
- `changeQty=expected-actual`

此 flow 成为该 SKU 的**最新 flow**（真源），对账下一轮 `selectLatestPerSku` 会取到这条 → `expected=force后的值` → Redis 与 flow 一致 → 不再撤销 force。

**执行顺序**：DB CAS（wms_inventory）→ 写 flow → Redis `bucket.set`。flow 在 Redis 前，确保即使 Redis 失败（DB+flow 已提交），对账也能从 flow 知道 expected=force 后的值 → under-count → 告警 → 管理员重试 force（此时 preview 取到的是 force 写的 flow → flowId 校验通过 → 不会重复改 DB，因为 actual==expected → 不再校正）。

**测试**：40 全绿（无回归）。

## H4-fix3 终审结论

### 结论

- 结论：**通过**
- `force-flow`：**已闭环**
- 全局扫：H4 当前无新的致命残留；模块 1 + H4 可进入下一阶段。

### 唯一修复项验收

- `force()` 已在 `DB CAS` 成功后、Redis `bucket.set` 前插入一条 `FORCE-RECONCILE` 修正 flow。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:108)。
- 该 flow 的 `bizNo="FORCE-RECONCILE"`、`bizType="ADJUST"`、`beforeAvailableQty=actual`、`afterAvailableQty=expected` 均已落地。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:109)。
- 执行顺序为 `DB CAS -> flow insert -> Redis set`，满足本轮要求。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:98)。

### 对账闭环判定

- `force` flow 能成为最新 flow：`wms_inventory_flow.id` 使用 MyBatis-Plus 全局 `ASSIGN_ID` 雪花策略，新增 flow 的 id 会成为当前插入序列里的新值；对账 SQL 使用 `MAX(id)` 选最新 flow，因此会取到这条 `FORCE-RECONCILE`。证据：[common-mybatis.yml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-common/ruoyi-common-mybatis/src/main/resources/common-mybatis.yml:26), [WmsInventoryFlowMapper.xml](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsInventoryFlowMapper.xml:13)。
- `afterAvailableQty=expected` 与 force 后 Redis 值一致；Redis set 成功时，对账看到 `actual == expected`，不会撤销 force 修正。
- Redis set 失败时，DB + force flow 已提交。下一轮对账会按 force flow 发现 Redis under-count 并告警；管理员重试 force 时，preview 会取到 force flow，`actual != expected`，重新执行 DB CAS + 新 force flow + Redis set。该恢复链可以闭环。
- 重试 force 的 DB CAS 可以通，因为每次 force 都重新读取当前 `wms_inventory.version` 后执行 CAS；首次 force 已提升 version，重试读取的是新 version，不会被旧版本卡死。证据：[WmsReconcileController.java](D:/githubxm/wms-ai/yhh/RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java:91)。

### 全局终扫

- C1：preview + flowId 校验已闭环，旧 flow 误砍路径关闭。
- C2：restock Redis 已移出 DB 事务，失败不静默；DB+flow 后 Redis 失败可经 force-reconcile 修复。
- H1：多桶 SKU 未指定完整维度时拒绝；单桶假设作为 MVP 已知边界接受。
- H2：force 写入修正 flow 后，不再被对账撤销。
- H3：`readCurrentAvailable` 已按完整维度查询。
- H4：`diff:{reservationId}` 串行化已收口并发双建窗口。

### 放行结论

- **模块 1 + H4 可进入下一阶段。**
- 剩余可接受残留：
  - 当前 Redis 库存桶仍是 `stock:sku:{skuId}` 单桶模型，需作为 MVP 边界继续显式约束。
  - `processRestock()` 的 Redis `get + set` 仍不是强原子热路径方案；因 R6 为低频管理链路，本轮不作为阻断项。

---

## ✅ 最终放行

**模块 1 + H4 可进入下一阶段。**

剩余 MVP 可接受残留（不阻断）：
- `stock:sku:{skuId}` 单桶假设（Redis key 单维度，同 SKU 多货主/多货态需 H4 后续升维）
- `processRestock()` 低频管理链路的非原子 `get + set`（非热路径，可接受）

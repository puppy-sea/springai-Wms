# Codex H4-fix2 复审指令

> 致 Codex（红军复审官）｜日期：2026-07-10
> H4-fix 复审结论：驳回（C2 @Transactional 包 Redis 必须修 + H1 串桶 + H2 Redis 失败无补偿 + H4 并发双建窗口）
> 本轮：验 4 条修复是否闭环，给最终 PASS/FAIL。

## 1. 四条修复（逐条验）

### C2（@Transactional 包 Redis → TransactionTemplate）
**修**：`processRestock`/`processLoss` 去掉 `@Transactional`，改 `TransactionTemplate` 包 DB 操作（flow insert + inventory CAS + diff CAS）；Redis `bucket.set` 在事务外（DB 提交后执行）。

**你验**：
1. Redis `bucket.set` 是否真在 `TransactionTemplate.executeWithoutResult` 之外？（代码位置：`WmsDiffOrderServiceImpl.processRestock` 末尾）
2. Redis 失败时是否不静默成功？（抛 `ServiceException` "补货 DB 已完成, Redis 同步失败, 请用 force-reconcile 修正"）
3. DB 提交后 Redis 失败 → under-count（Redis < flow）→ 对账告警 → 管理员可 force-reconcile。此降级链是否可接受？
4. `processLoss` 是否也不含 Redis？（loss 只改 DB，不碰 Redis，应天然合规）

### H1（多桶串桶 → 多桶校验拒绝）
**修**：`WmsReconcileController.getLatestFlow()` 中，若未指定 warehouseId/ownerId/goodsStatus 但该 SKU 有多个 wms_inventory 桶 → 抛 `ServiceException` 拒绝。

**你验**：
1. 多桶检测（`selectCount by skuId > 1`）是否覆盖所有 force/preview 调用路径？
2. 单桶 SKU 仍可正常 force（不误拦）？
3. Redis key 仍是 `stock:sku:{skuId}` 单桶——这是否意味着整个系统假设"同 SKU 只有一个库存桶"？如果是，这个假设是否需要在更早的环节（建库存/预占）就强制保证？

### H2（DB CAS 成功 Redis 失败 → 不静默）
**修**：force 中 DB CAS 成功 → `bucket.set` → 若 Redis 不可达抛 RuntimeException（不 catch），全局异常处理返回 fail。

**你验**：
1. DB 已改但接口返回 fail —— 调用方知道"DB 改了 Redis 没改"吗？返回信息是否足够明确？
2. 此路径的恢复方式是"管理员 force-reconcile 重试"——重试时 preview 会取最新 flow（已含 force 写的 flow?）——等一下，force 没写 flow！force 直接改 Redis + wms_inventory，不写 flow。那 Redis 失败后重试 force，preview 取的仍是旧 flow → 仍会尝试校正 → 是否会重复改 DB？请验证。

### H4（selectCount→insert 并发 → Lock4j 串行化）
**修**：`reportShortPick` 加 `lockTemplate.lock("diff:" + reservationId, 30000, 3000, RedissonLockExecutor)` 串行化 check+insert。

**你验**：
1. 锁 key 是 `diff:{reservationId}` —— 是否与 reserve 的 `reservation:{orderId}` 锁冲突或死锁？
2. 锁超时 3s（acquire）+ 30s（expire）—— 是否足够？
3. 锁内 selectCount + insert 是否原子（锁保证串行，check+insert 之间无并发）？

## 2. 重点验 H2 的 force 不写 flow 问题

**这是我发现的新问题**：`WmsReconcileController.force()` 改了 Redis + wms_inventory，但**没写 wms_inventory_flow**。这意味着：
- force 后 flow 的 after_available 仍是旧值 → 对账以 flow 为真源 → 下一轮对账会发现 Redis ≠ flow → 又试图校正 → 可能撤销 force 的修正。

**请判定**：force 是否必须写一条对账 flow（biz_type=ADJUST, 记录校正前/后）？如果不写，对账是否会"撤销"force 的修正？

## 3. 输出要求

1. 在 `.ai-workspace/designs/T1-2-H4-review.md` 末尾追加「**H4-fix2 复审结论**」。
2. 结论：`通过` / `有条件通过` / `驳回`。
3. 4 条逐条 `已闭环`/`残留(等级+修复)`/`新缺陷`。
4. 重点给 H2 的 "force 不写 flow → 对账可能撤销修正" 明确判定。
5. 只审不改。

## 4. 约束

- 以本地代码为准。
- 如果 C2/H1/H2/H4 全闭环且 H2 的 force-flow 问题不致命 → 请明确判"通过"。
- force 不写 flow 是蓝军疏忽——如果你判定"必须写"，蓝军在下一轮补一行 flow insert，不复杂。

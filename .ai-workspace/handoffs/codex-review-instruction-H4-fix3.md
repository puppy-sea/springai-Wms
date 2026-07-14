# Codex H4-fix3 终审指令

> 致 Codex（红军复审官）｜日期：2026-07-10
> H4-fix2 复审结论：驳回（唯一阻断：force 不写 flow → 对账撤销 force 修正）
> 本轮：验 1 条修复是否闭环，给最终 PASS/FAIL。

## 1. 唯一修复项

### force 补写修正 flow

**问题**：`force()` 改 Redis + wms_inventory 但不写 `wms_inventory_flow` → 对账以 flow 为真源 → 下一轮对账发现 Redis ≠ flow（flow 旧值）→ 撤销 force 修正。

**修**：`WmsReconcileController.force()` 在 DB CAS 成功后、Redis 改前，`flowMapper.insert()` 写一条 `FORCE-RECONCILE` 修正 flow：
- `bizNo="FORCE-RECONCILE"`, `bizType="ADJUST"`
- `operationType` = actual > expected ? DECREASE : INCREASE
- `beforeAvailableQty=actual`, `afterAvailableQty=expected`
- `changeQty=expected-actual`

此 flow 成为该 SKU 最新 flow → 对账 `selectLatestPerSku` 取到它 → expected=force 后值 → Redis 与 flow 一致 → 不撤销。

**执行顺序**：DB CAS（wms_inventory version）→ 写 flow → Redis `bucket.set`。flow 在 Redis 前，确保 Redis 失败时 DB+flow 已提交 → 对账 under-count 告警 → 管理员重试 force → preview 取 force 写的 flow → flowId 校验通过 → actual==expected → 不再校正（幂等）。

**代码位置**：`WmsReconcileController.java` force() 方法内，DB CAS 之后、bucket.set 之前。

## 2. 你要验

1. force 写的 flow 是否真能成为"该 SKU 最新 flow"？（`selectLatestPerSku` 按 `MAX(id)` 取，force flow 的 id 是新雪花 → 应为最新。请确认。）
2. force flow 的 `afterAvailableQty=expected` 是否与 force 后 Redis 值一致 → 对账不再撤销？
3. Redis 失败时（DB+flow 已提交，Redis 未改）→ 对账 sees Redis < flow(after=expected) → under-count → 告警 → 管理员重试 force → preview 取 force flow（flowId 校验通过）→ actual=Redis(旧) ≠ expected=flow(after) → force 再次执行 → DB CAS → 写新 flow → Redis set → 成功。**此恢复链是否闭环？**
4. 重试 force 时 DB CAS 是否会失败（wms_inventory version 已被首次 force 改过）→ 返回 CAS 失败 → 管理员需重新 preview → preview 取最新 flow（首次 force 写的）→ actual=Redis(旧) expected=flow(after) → force 执行 → DB selectOne 读到 inv（version=首次+1）→ CAS WHERE version=首次+1 → 成功。**此路径是否通？**

## 3. 输出要求

1. 追加「**H4-fix3 终审结论**」到报告末尾。
2. 结论：`通过` / `驳回`。
3. force-flow 修复：`已闭环` / `残留`。
4. 全局扫：H4 全部（C1/C2/H1/H2/H3/H4 + force-flow）是否无致命残留。
5. 如果通过，明确"模块 1 + H4 可进入下一阶段"。

## 4. 约束

- 这是 H4 终审。如果 force-flow 闭环 + 无新致命 → **明确判"通过"**。
- 剩余"可接受残留"（H1 单桶假设、Redis key 单维度）属已知 MVP 边界，不作为驳回理由。

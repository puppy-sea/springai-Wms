# Codex H4-fix 复审指令

> 致 Codex（红军复审官）｜日期：2026-07-10
> H4 审查结论：驳回（C1 force 误砍 + C2 restock 永久空卖 + 4 高危）
> 本轮：验 6 条修复是否闭环，查新引入缺陷。

## 1. 六条修复（逐条验）

### C1（P0→两阶段 preview+flowId 校验）
**修**：`GET /wms/reconcile/preview` 返回 `{flowId, actual, expected, diff}`；`POST /force?skuId=&flowId=` 执行前重新查最新 flow，校验 flowId 仍匹配，不匹配拒绝。DB CAS 先成功 → Redis 后改。

**你验**：
1. preview → force 之间 flowId 仍最新校验是否真堵住"过时 flow 误砍"？
2. DB CAS 先 → Redis 后改的顺序是否安全（DB 失败不改 Redis）？
3. 并发 force 同 SKU 是否互相干扰？

### C2（P0→restock 同步回 Redis + wms_inventory）
**修**：`processRestock` 读 Redis 当前值 → 算 after=before+缺口 → 写 flow → `bucket.set(after)` 回 Redis → CAS wms_inventory available=after。补货闭环完整。

**你验**：
1. restock 后 Redis available 是否真的 +缺口（不再 permanent under-count）？
2. **`processRestock` 是 `@Transactional`，里面含 Redis `bucket.set()`——是否违反 C2（禁 @Transactional 包 Redis）？** 蓝军认为 restock 是管理操作（非热路径），可接受。请判定。
3. 读 Redis → 算 after → 写 Redis 之间有无并发竞态（两个 restock 同 SKU）？

### H1（P1→多维口径统一）
**修**：force/reconcile + readCurrentAvailable 统一按 `skuId+warehouseId+ownerId+goodsStatus` 查 flow + inventory。

**你验**：同 SKU 多货主/多货态并存时是否仍串桶？Redis key 是 `stock:sku:{skuId}`（单桶），flow/inventory 是多维——force 写 Redis 时是否仍按单桶写？这是否仍是 H1 残留？

### H2（P1→DB CAS 先，Redis 后）
**修**：force 先 CAS wms_inventory（检查 affected），成功才改 Redis；CAS 失败返回失败。

**你验**：DB CAS 成功但 Redis `bucket.set` 失败时——DB 已改 Redis 未改，如何处理？是否需要补偿？

### H3（P1→readCurrentAvailable 完整维度）
**修**：`readCurrentAvailable(WmsDiffOrder diff)` 按 `skuId+warehouseId+ownerId+goodsStatus` 查。

**你验**：是否与 flow/inventory 维度一致？

### H4（P1→shortageQty 边界 + 幂等）
**修**：`shortageQty > 0 && <= reservedQty`；同 reservation 只允许一张未终态(0/1/2)差异单。

**你验**：是否漏了"同一 reservation 并发上报两张"的竞态窗口（selectCount → insert 之间）？

## 2. 重点攻 C2 的 @Transactional 包 Redis

**这是我最没把握的点**。`processRestock` 是 `@Transactional`，里面 `bucket.set(after)` 是 Redis 操作——技术上违反 C2。但 restock 是管理操作（非热路径），一天触发不了几次。

**请明确判定**：
- 可接受（管理操作，非热路径，C2 适用于热路径）？
- 必须修（改为 Redis 在 @Transactional 外，用 TransactionTemplate 包 DB）？

## 3. 输出要求

1. 在 `.ai-workspace/designs/T1-2-H4-review.md` 末尾追加「**H4-fix 复审结论**」。
2. 结论：`通过` / `有条件通过` / `驳回`。
3. 6 条逐条 `已闭环`/`残留(等级+修复)`/`新缺陷`。
4. 重点给 C2 的 `@Transactional` 包 Redis 明确判定（可接受 vs 必须修）。
5. 只审不改。

## 4. 约束

- 以本地代码为准。
- H1-H3 已 v5 终审通过，本轮只审 H4-fix 修改（`WmsReconcileController` / `WmsDiffOrderServiceImpl`）。
- 如果 C2 的 `@Transactional` 包 Redis 是唯一残留且你判定"管理操作可接受"，请明确判"通过"。

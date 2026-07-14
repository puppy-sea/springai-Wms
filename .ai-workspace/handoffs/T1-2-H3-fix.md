# Handoff T1-2-H3-fix：红军驳回 P0/P1 修订

> 阶段：T1-2 H3 修订（基于 Codex 驳回报告）
> 日期：2026-07-09
> 上游：`.ai-workspace/designs/T1-2-module1-core-transaction-review-H1H2H3.md`（驳回，5 P0 + 4 P1）
> 状态：**待执行**

## 修订项

### P0
- **A1 补偿超加**：`release.lua` 幂等化（`SETNX reservation:{orderId}:reverted` 标记，已回加则跳过 INCRBY）；`CompensateJob` 去掉"Lua 失败回退 revert_applied=0"（改为幂等 Lua 安全重试，revert_applied 仅作完成标记）。
- **A2 对账砍合法回加（含 flow after=0 致命 bug）**：
  - 修 H2 flow writer：reserve flow 用 Lua before/after（已对）；**confirm flow `after_available` = 当前 Redis 值**（confirm 不动 available）；**release flow `after_available` = Lua 回加后值**（predicted = Redis当前+changeQty）。不再置 0。
  - 对账 expected = flow after（真值）；under-count（Redis<expected，可能回加 pending）仍只跳过不上调；over-count（Redis>expected）才向下校正。
- **A3 接管双扣**：`IdempotentService` 加 `verifyOwnership(key, owner)` + `heartbeat`；**reserve 在 Lua 扣减前调 verifyOwnership**，owner 变了则 abort（旧实例被接管后不再扣减）。release 回加已由 A1 幂等 Lua 保护，无需 fencing。
- **A4 release 崩溃孤儿**：release 的订单 CAS `affected=0` 时，若 status=6(已释放) → **markSuccess + 返回成功**（幂等收口），不抛；status=3 → 抛 ALREADY_CONFIRMED。
- **A5 TTL 污染幂等**：`TtlReleaseJob` 调 release 前 **先 SELECT order 状态**，非 2(预占成功) 直接跳过，不进 tryAcquire。

### P1
- **B2 对账 CAS**：`ReconcileJob.syncInventory` 读 version，带 `version` 条件 CAS 更新。
- **B3 补偿事件 claim**：`CompensateJob` 加事件 `casClaimEvent`（status 0→2 processing）抢占；run 开头重置超时 status=2→0（防实例崩溃后卡死）。
- **B1 reserved_qty 不变**：实体注释固化不可变；无 update 路径（已满足，文档化）。
- **B4 available-only 限制**：文档明确 total/locked/frozen 未闭环（MVP 已知欠账，H4 补）。

## 测试
- 补 `CompensateJobTest.idempotent_lua_no_double_incrby_on_retry`（模拟 Lua 超时但成功 → 重试不超加）。
- 补 `ReconcileJobTest` 不再砍合法回加（release flow after=100 + Redis=100 → 不动）。
- 补 `reserve` fencing 测试（owner 变更后 reserve abort）。
- 补 release 幂等收口测试（重复 release → 返回成功不抛）。
- 全套件回归。

## 验收
- Codex 5 P0 全修；B2/B3 修；B1/B4 文档。
- 全套件绿。

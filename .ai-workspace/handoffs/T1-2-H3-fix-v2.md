# Handoff T1-2-H3-fix-v2：复审残留 P0 修订

> 基于 Codex v2「有条件通过」残留项：A2/A3 仍致命，A4 仍高危。
> A1 降高危(有效未完全封口)、A5/B2/B3 可接受。

## 修订项

### A3（致命→硬 fencing 进 Lua）
- `IdempotentService.tryAcquire` claim/takeover 时在 Redis 写 `idem:{key}:owner` = ownerInstance（TTL=processing_ttl）；`heartbeat` 续期；`markSuccess/markFail` 删除。
- `reserve.lua` 加 `ownerToken` ARGV：**DECRBY 前原子校验** `GET idem:{key}:owner == ownerToken`，不等则返回 `code=3 FENCING_FAILED`（check+扣减在同一 Lua 原子，消除 TOCTOU）。
- `InventoryLuaExecutor.executeReserve` 传 ownerToken；code=3 → 抛 `PROCESSING_IN_PROGRESS`（被接管，调用方重试）。
- H2 reserve：传 `idempotentService.getOwnerInstance()` 作 token；保留 heartbeat（续 Redis owner TTL），DB verifyOwnership 退为冗余（Lua fencing 是权威）。

### A2（致命→对账 quiet-guard）
- 根因：flow after 是读时值，per-order 锁不挡同 SKU 跨订单 → 对账 over-correct DOWN 砍合法回加。
- 修：`ReconcileJob` auto-correct DOWN **仅对 quiet SKU**（latest flow.create_time <= now-60s，无在途）；active SKU（recent flow）只检测+告警，不自动改 Redis。under-count 仍只告警。
- `selectLatestPerSku` 返回 create_time。

### A4（高危→诚实状态）
- release CAS `affected=0` + status=6：先 SELECT reservations，**全部 RELEASED(4)** 才 markSuccess（`revertDeferred = any revert_applied=0`，诚实反映回加补偿中）；**有非 RELEASED** → 抛 UNKNOWN（不掩盖脏态）。

## 验收
- A3: Lua fencing 测试（owner 变更后 reserve.lua 返回 FENCING_FAILED，不扣减）。
- A2: active SKU（recent flow）over-count 不自动砍；quiet SKU 才砍。
- A4: 已释放+revert_applied=0 → 返回成功+revertDeferred=true；不一致态 → 抛 UNKNOWN。
- 全套件回归 + 交 Codex v3。

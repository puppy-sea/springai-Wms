# Codex v5 终审指令：T1-2 模块 1 H3-fix-v4（致命孤儿修复终核）

> 致 Codex（红军复审官）｜日期：2026-07-09
> v4 结论：驳回（v3 的 heartbeat 引入"Lua 成功→DB 落库前 setOwnerRedis 失败抛异常→Redis 已扣无回滚"致命孤儿）
> v4 回应：已追加在原报告末尾「蓝军修订回应 v4」节
> 本次：**终审。验 1 条致命修复是否闭环，终扫确认无新窗口，给 PASS/FAIL。**

## 1. 致命孤儿修复（验 1 条）

**v4 致命**：`reserve` 链路 `Lua 成功 → heartbeat(setOwnerRedis 3 次失败→抛) → try{DB}catch{safeRevertRedis}` —— heartbeat 在 try 之前，抛异常逃逸 → Redis 已扣、DB 未落、无回滚。

**v4 修**：`IdempotentServiceImpl.heartbeat` 的 `setOwnerRedis` 包 try-catch，**best-effort（失败只 log.warn 不抛）**。

**你验**：
1. heartbeat 失败后是否真能继续走到 `try{DB 落库}catch{safeRevertRedis}`（不再逃逸）？
2. heartbeat best-effort 后，owner key 未续期 → 120s 过期 → 是否回退到 v3 已判"高危非致命"的 TTL 边界（不再升级为致命）？
3. 有无"heartbeat 失败 → DB 也失败 → safeRevertRedis 也失败（Redis 挂）"的三连失败路径？此路径是否有补偿兜底（safeRevertRedis 写补偿事件 + 对账）？是否可接受（Redis 全挂 = 系统级故障，非代码缺陷）？

## 2. 终扫（最后一次）

对 `reserve` 全链路做最后一次逃逸路径扫描：

```
tryAcquire(owner key 重试3次) → heartbeat → verifyOwnership → Lua(原子fencing+DECRBY) 
→ heartbeat(best-effort不抛) → try{DB落库}catch{safeRevertRedis+补偿事件} → markSuccess(删owner key)
```

确认：**Lua 成功后，无论后续哪一步失败（heartbeat/DB/safeRevertRedis），都有补偿兜底或可接受降级，不存在"Redis 已扣、无记录、无回滚"的逃逸路径。**

## 3. 输出要求

1. 在原报告末尾追加「**复审结论 v5（终审）**」节。
2. **最终结论**：`通过` / `驳回`。
3. 致命孤儿：`已闭环` / `残留`。
4. 终扫：`无逃逸路径` / `仍有 X`。
5. 如果通过，明确"模块 1 核心交易链路可进入 H4 / 集成压测"。
6. 只审不改。

## 4. 约束

- 这是第 5 轮终审。A3 Lua fencing 已闭环（v3 确认），A1/A2/A4 已闭环（v2-v3 确认），4 边界项已硬化（v3）。本轮只验 v4 的 1 条致命修复 + 终扫。
- 如果致命孤儿闭环 + 终扫无新逃逸 → **请明确判"通过"**。不要因"理论上的极端边界"（如 Redis 全挂三连失败）而继续驳回——那属于系统级故障容灾，非代码缺陷。
- 残留必须是"代码逻辑层面的逃逸路径"，不接受"基础设施挂了"式结论。

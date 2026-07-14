# Codex v4 终审指令：T1-2 模块 1 H3-fix-v3（边界硬化终核）

> 致 Codex（红军复审官）｜日期：2026-07-09
> v3 结论：有条件通过（A3 TOCTOU 已闭环，4 边界项待修）
> v3 回应：已追加在原报告末尾「蓝军修订回应 v3」节
> 本次：**终审。核验 4 边界修复是否闭环，给出最终 PASS/FAIL。**

## 1. v3 四条边界修复（逐条验）

### ① DB-Redis 非原子 → setOwnerRedis 重试 3 次 + 自愈
- **修**：`IdempotentServiceImpl.setOwnerRedis` 循环 3 次；全败抛 `ServiceException`，DB 记录留 PROCESSING，120s 后被接管自愈。
- **你验**：重试 3 次是否足够（Redis 短暂抖动）？全败后"留 PROCESSING + 120s 接管"是否真能自愈（新 owner 的 tryAcquire → TAKEOVER → setOwnerRedis 重写 key）？有无"永久卡死 PROCESSING 无 owner key"的路径？

### ② TTL 60s → 120s + DB 落库前 heartbeat
- **修**：`DEFAULT_PROCESSING_TTL_SEC` 60→120；`InventoryReservationServiceImpl.reserve` 在 DB 落库前再调 `heartbeat`（续 owner key TTL）。
- **你验**：120s 是否覆盖业务最大执行时间（Lua + DB 落库）？heartbeat 位置（Lua 后、DB 前）是否覆盖了最长段（DB 落库）？是否仍有"owner key 过期 → 重试 → 自接管 → 二次 DECRBY"窗口？

### ③ create_time=null → active（保守跳过）
- **修**：`ReconcileJob.run` — `f.getCreateTime() == null || f.getCreateTime().getTime() > quietThreshold` → null 视为 active → 跳过 auto-down。
- **你验**：null→active 是否保守正确（不砍比砍安全）？有无 flow 的 create_time 实际为 null 的路径（MetaObjectHandler 是否总会填充）？

### ④ 热 SKU over-count 自愈 → 文档化 + H4 端点
- **现状**：热 SKU（持续有 flow）永远 active → over-count 只告警不自修。A1 已堵 over-count 源。
- **你验**：MVP 可接受（无新增 over-count 源 + 历史脏数据人工修）还是必须 H4 补 force-reconcile？

## 2. 终审全局检查（最后一次全链路扫）

请做一次**全局超卖/空卖/双扣路径扫描**，确认无残留致命窗口：

- **reserve 路径**：tryAcquire（owner key 重试）→ heartbeat → verifyOwnership → Lua（fencing 原子）→ heartbeat → DB 落库 → markSuccess（删 owner key）。有无双扣窗口？
- **release 路径**：订单 CAS → reservation 1→4 → flow（真值）→ Lua 回加（SETNX 幂等）→ revert_applied=1 / 补偿事件。有无超加窗口？
- **补偿路径**：CompensateJob claim（0→2 租约）→ 幂等 Lua（SETNX）→ revert_applied=1 / 死信。有无重复 INCRBY？
- **对账路径**：quiet-guard（active 跳过 / quiet 才 down）+ under-count 只告警 + CAS version。有无误砍合法库存？
- **崩溃恢复**：release 崩溃 → 重试 status=6 → A4 查 reservations → 全 RELEASED 才收口。有无孤儿/伪装？

## 3. 输出要求

1. 在原报告末尾追加「**复审结论 v4（终审）**」节。
2. **最终结论**：`通过` / `有条件通过（列残留 + 是否阻断上线）` / `驳回`。
3. 4 边界项逐条 `已闭环`/`残留(等级)`。
4. 全局扫描：明确"无超卖/空卖/双扣残留"或"仍有 X 路径"。
5. 如果判"通过"，明确"模块 1 核心交易链路可进入 H4 / 集成压测"。
6. 只审不改。

## 4. 约束

- 以本地代码为准。
- 这是终审——如果 4 边界项闭环 + 全局无致命残留，请明确判"通过"，不要留模糊。
- 残留必须是"具体触发场景 + 等级 + 是否阻断上线"，不接受空泛。

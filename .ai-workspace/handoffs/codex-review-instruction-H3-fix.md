# Codex 复审指令：T1-2 模块 1 H3-fix（驳回后修订复核）

> 致 Codex（红军复审官）｜日期：2026-07-09
> 上次结论：驳回（5 P0 + 4 P1），报告见 `.ai-workspace/designs/T1-2-module1-core-transaction-review-H1H2H3.md`
> 本次任务：**复核蓝军修订是否真闭环，并查修复是否引入新缺陷。**

## 0. 背景

蓝军按你的驳回报告逐条修了 A1-A5 + B2/B3（B1/B4 文档化），并新增 3 个 P0 证明测试，全套件 38 测试绿。修订回应矩阵已追加在原报告末尾「蓝军修订回应」节。

请你**不要轻信测试绿**，重点核验修复是否真堵住攻击窗口、以及是否引入新风险。

## 1. 修复清单（逐条验真伪）

| 编号 | 蓝军声称修复 | 你要验 |
|---|---|---|
| A1 | `release.lua` SETNX `reservation:{orderId}:reverted` 幂等；CompensateJob 不再回退 revert_applied | ① SETNX 与 INCRBY 是否在同一 Lua 原子内（不可被"SETNX 成功但 INCRBY 前崩溃"拆开）；② 标记 key 作用域是 orderId，是否存在"同 orderId 跨次释放"被误拦或漏拦；③ 24h TTL 到期后重放是否会再次 INCRBY（即 TTL 是否覆盖补偿窗口）；④ `alreadyReverted` 解析是否真生效 |
| A2 | confirm/release flow `after_available` 改真值（confirm=当前 Redis；release=当前+聚合量）；不再置 0 | ① **关键**：release flow `after`=read 时 Redis 值+聚合量，但读与 Lua 之间若有**同 SKU 跨订单**操作（per-order 锁不挡跨订单），flow after 会失真 → 对账 over-correct DOWN 是否仍空卖？这是 A2 残留窗口，请判定是否仍致命；② confirm flow `after`=读时 Redis，同样跨订单竞态是否失真 |
| A3 | `verifyOwnership`+`heartbeat`；reserve 在 Lua 前 fencing | ① **TOCTOU**：verifyOwnership（读 DB owner）与 Lua 之间非原子，接管可发生在两者之间 → 旧实例仍可能 Lua 双扣。判定此窗口是否仍致命，是否必须 fencing token 进 Lua；② heartbeat 是否真在业务路径调用（不是声明了没用）；③ confirm/release 是否也需要 fencing（release 回加由 A1 幂等保护，但 confirm 改 DB 状态） |
| A4 | release CAS `affected=0` 且 status=6 → markSuccess 返回成功 | ① status=6 但 reservation 未 RELEASED（不一致态）时 A4 直接返回成功是否掩盖了不一致；② 是否漏了"status=6 但回加未完成（revert_applied=0）"的情况——此时返回成功是否对调用方误导 |
| A5 | TtlReleaseJob 先 SELECT order 状态，非 2 跳过 | ① 预判与 release CAS 之间的 TOCTOU 是否由 release CAS 兜底（应是）；② 预判是否引入新查询负担；③ 是否仍有 PROCESSING 残留路径 |
| B2 | syncInventory 带 version CAS | ① 读 version 与 update 之间 TOCTOU（CAS 失败跳过本轮，是否可接受）；② 多实例对账是否仍可能重复读同一 expected |
| B3 | 事件 claim（0→2）+ 设 next_retry_at 租约 + run 开头重置卡死 status=2→0 | ① claim 租约到期后 stuck reset 是否真能命中（next_retry_at 非 null）；② 重置与正常 retry-pending（status=0 + next_retry_at 未来）是否冲突；③ 多实例 claim 后一个崩溃、另一个重置是否会重复处理（A1 幂等 Lua 是否兜住） |

## 2. 重点攻这两条（我最没把握）

- **A2 跨订单竞态**：flow after 真值依赖"读 Redis 时刻"，但锁是 per-order，不挡同 SKU 跨订单。两个订单同 SKU 交错 reserve/release，flow after 可能失真，对账 over-correct DOWN 仍可能空卖。请判定残留风险等级 + 给修复（是否需 per-SKU 锁，或对账 expected 改用"flow after + 待落库变更"补偿）。
- **A3 TOCTOU**：verifyOwnership 与 Lua 非原子。接管发生在两者之间 → 旧实例 Lua 双扣。是否必须 fencing token 进 Lua（reserve.lua 扣减前校验 token == 当前 owner）。

## 3. 回归检查（修复是否引入新缺陷）

- release.lua 改幂等后，H2 release 正常路径是否仍正确回加（SETNX 首次不命中 → INCRBY）。
- CompensateJob 去掉 revert_applied 回退后，真 Lua 失败（Redis 不可达）的重试链是否仍收敛到死信。
- A4 改动后，confirm-vs-release 并发是否仍"恰一胜"（release 赢路径未变；confirm 赢 → release 抛 ALREADY_CONFIRMED 未变）。
- B3 claim 租约是否影响正常事件流转（claim→success 之间 next_retry_at 残留是否干扰）。

## 4. 输出要求

1. 在原报告 `.ai-workspace/designs/T1-2-module1-core-transaction-review-H1H2H3.md` 末尾追加「**复审结论 v2**」节。
2. 结论：`通过` / `有条件通过（列残留修改项）` / `驳回（列未闭环项）`。
3. 逐条对照 §1 表格：每项 `已闭环`/`残留(等级+修复)`/`新缺陷`。
4. 重点给 A2 跨订单竞态、A3 TOCTOU 明确判定（致命/可接受/需修）。
5. 只审不改。

## 5. 约束

- 以本地代码为准（`RuoYi-Vue-Plus-5.X/ruoyi-modules/ruoyi-wms/`），不臆测。
- 验真伪要看代码实际逻辑 + 测试是否真覆盖该分支，不接受"测试绿即安全"。
- 残留项必须有具体触发场景。

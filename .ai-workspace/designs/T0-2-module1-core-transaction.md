# T0-2 模块 1 详细设计：核心交易与并发控制（出库预占 / 确认 / 释放）

> 阶段：T0-2 模块 1（核心交易与并发控制）
> 产物类型：设计型（designs/）
> 日期：2026-07-08
> 版本：**v2.0（红军审查补丁后终版）**
> 上游：T0-1 架构宪法 v2 + 《场景决策清单》（19 条已拍板）+ 《红军审查报告》（6 P0 + 3 P1）
> 下游：v2.0 锁定 → 进入 T1 编码实现阶段
> 状态：**v2.0 已锁定**

---

## 版本历史

### v1.0 → v2.0 核心变更（基于红军审查）

| 修复项 | 等级 | v1.0 缺陷 | v2.0 补丁 |
|---|---|---|---|
| R1 | P0 | release 的 CAS 成功后 Lua 回加失败 → "少回加"永久亏损，仅靠对账 | 新增 `RELEASE_REVERT_PENDING` 补偿事件 + `revert_applied` 标记 + 补偿 Job 幂等重试 + 修复 SLA；对账降为兜底 |
| R2 | P0 | INSERT PROCESSING 后崩溃 → 幂等孤儿态永久卡死 | `wms_idempotent_log` 增 `processing_expire_at`/`owner_instance`/`heartbeat_at` + 超时原子接管 + 扫表清理 Job + 独立幂等状态机 |
| R3 | P0 | Lua KEYS 与 items 位置错配 → silent corruption 超卖 | 接口层强制按 `skuId` 全排序生成 canonical KEYS+items；Lua 内防御校验 `KEYS[i]` 必含对应 `sku_id`；首次结果落标准序供重试复用 |
| R4 | P0 | S19 脑裂窗口未写铁律，Lua 可能建在不一致视图 | 库存 Lua 只走主节点、禁读写分离；主从切换/续约失败率激增时切"限流+串行+暂停热点"保护模式；锁降级为协调器，正确性靠 唯一预占记录+流水+对账 |
| R5 | P0 | 补偿 Job 重发 MQ 下游幂等未封口 → 重复接单 | MQ 消息体写死跨系统 `eventId`/`bizKey`/`reservationId`/`operationType`；下游同业务键 UNIQUE 幂等；重发原样复用首次键，禁重建；列为编码前置条件 |
| R6 | P0 | CONFIRMED 后缺货无闭环，编码时易被私自打开 CONFIRMED→RELEASED | 新增"确认后缺货补偿协议"：独立差异单状态机 + 反向流水 + 下游撤销/补发事件；**绝不打开 CONFIRMED→RELEASED** |
| H1 | P1 | confirm/release 双 affected=0 的"无人区"第三态未处理 | affected=0 后必 `SELECT status,last_op` 细分 ALREADY_CONFIRMED/ALREADY_RELEASED/UNKNOWN_STATE；UNKNOWN 告警挂人工 |
| H2 | P1 | 波次取消逐单释放 → 1000 次 Redis/DB 往返热点风暴 | 批量释放协议：聚合同 SKU 批量回加 + 分片补偿分批执行 + 单批次节奏限制 |
| H3 | P1 | TTL 同时到期 → 释放二次雪崩打爆补偿系统 | TTL 随机抖动 + 扫表分片/分页/时间窗 + 释放 Job 限速器+背压 + 热点波次梯度过期 |

> 修补底线：v2.0 全程不违背 T0-1 宪法——未引入分布式事务、ES 不持真值（本模块不涉 ES）、不用 `@Transactional` 包 MQ/Redis、仍是 Redisson+Lua+最终一致+对账闭环。

---

## 0. 拍板基线（已锁定，沿用 v1.0）

| 场景 | 拍板 | 场景 | 拍板 |
|---|---|---|---|
| S1 异步落库+对账 | A | S11 确认后缺货走盘亏 | A（v2.0 由 R6 补全闭环） |
| S2 Lua All-or-Nothing | A | S12 波次取消逐单释放 | A（v2.0 由 H2 升级为批量协议） |
| S3 整单失败不拆单 | A | S13 同步释放+补偿+对账 | A（v2.0 由 R1 精化补偿） |
| S4 预占不拆单 | A | S14 复合幂等键 | A（v2.0 由 R2/R5 强化） |
| S5 波次逐单预占 | B | S15 待通知事件+补偿Job | A（v2.0 由 R5 封口下游） |
| S6 预占只锁汇总 | B | S16 CAS 乐观锁 | A（v2.0 由 H1 补第三态） |
| S7 确认=全量 | B | S17 复合幂等键 | A |
| S8 同步释放+CAS | A | S18 单key+Redisson限流 | B |
| S9 释放回可用+差异单旁路 | A | S19 对账兜底(脑裂) | A（v2.0 由 R4 写保护模式） |
| S10 keyspace通知+扫表兜底 | A+B（v2.0 由 H3 防雪崩） | | |

## 0.1 Redis 可用量模型（v1.0 沿用 + R1 增量）

Redis 仅维护**可用量 `available`**（key: `stock:sku:{sku_id}`），不维护预占量计数。

| 操作 | 对 Redis `available` 的影响 | v2.0 增量 |
|---|---|---|
| 预占 reserve | `available -= qty`（Lua All-or-Nothing） | KEYS 排序+防御校验（R3） |
| 确认 confirm | **不动** `available`（仅 CAS 状态翻转 + flow） | 不变 |
| 释放 release | `available += qty`（Lua 回加，仅 CAS affected=1 后） | 回加失败落 `RELEASE_REVERT_PENDING`（R1） |

> `confirm` 不触碰 Redis、`release` 回加严格后置于 CAS 成功——是 S16 CAS 防踩踏成立的两个前提，v2.0 不变。

## 0.2 关键表结构增量（v2.0 新增字段）

- `wms_stock_reservation` 增：`revert_applied`(bool, 默认 false)、`release_event_id`、`last_op`(enum: PREEMPT/CONFIRM/RELEASE/SHORT_PICK)
- `wms_idempotent_log` 增：`processing_expire_at`、`owner_instance`、`heartbeat_at`、`result_code`、`result_body`、`canonical_items`（首次标准序，R3）
- 新增表 `wms_inventory_compensate`（补偿事件表）：`event_id`、`type`(RELEASE_REVERT_PENDING/MQ_RETRY_PENDING)、`biz_key`、`payload`、`status`、`retry_count`、`next_retry_at`、`sla_deadline`
- 新增表 `wms_diff_order`（差异单/盘亏单，R6）：见 §7

---

## 1. 预占状态机定义

### 1.1 `wms_stock_reservation` 主状态机（v2.0）

```mermaid
stateDiagram-v2
    [*] --> PENDING : reserve 成功\n(Lua All-or-Nothing 扣减 available,\n写 reservation + flow)
    PENDING --> CONFIRMED : confirm\n[CAS: WHERE id=? AND status='PENDING' AND version=?]\n→ 不动 available
    PENDING --> RELEASED : release(取消/超时/缺货)\n[CAS: WHERE id=? AND status='PENDING' AND version=?]\n→ Lua 回加 available(失败走 R1 补偿)
    CONFIRMED --> [*] : 终态(不可回退,\n绝不 CONFIRMED→RELEASED)
    CONFIRMED --> 差异单 : 旁路: 拣货缺货/破损(R6)\n[不改 reservation 状态,\n触发 wms_diff_order]
    RELEASED --> [*] : 终态
    note right of PENDING
        TTL expire_at + 随机抖动(H3)
        keyspace 通知 + 扫表兜底
        CAS 保证 PENDING 只能被
        confirm 或 release 之一改走
    end note
    note right of RELEASED
        revert_applied 标记:
        Lua 回加成功 → true
        Lua 回加失败 → false + 落
        RELEASE_REVERT_PENDING 补偿事件(R1)
        补偿 Job 幂等重试, SLA 内补回
        对账 Job 兜底校验 revert 一致性
    end note
    note right of CONFIRMED
        S11/R6: 确认后缺货走差异单
        状态机, 修复 available 仅经
        RESTOCK 路径, 绝不二次 release
    end note
```

### 1.2 `wms_idempotent_log` 状态机（v2.0 新增，R2）

```mermaid
stateDiagram-v2
    [*] --> PROCESSING : INSERT[UNIQUE idempotent_key]\n携带 processing_expire_at,\nowner_instance, heartbeat_at
    PROCESSING --> DONE_SUCCESS : 业务成功 → 落 result_code/result_body/canonical_items
    PROCESSING --> DONE_FAIL : 业务失败(如 STOCK_INSUFFICIENT) → 落结果
    PROCESSING --> PROCESSING : 超时接管(R2):\n旧记录 processing_expire_at 过期 →\nCAS 抢占(UPDATE owner WHERE owner=旧 AND status=PROCESSING) →\n继续执行
    PROCESSING --> [*] : 扫表 Job 清理超长孤儿(双保险)
    DONE_SUCCESS --> [*] : 命中 → 原样回放首次成功结果
    DONE_FAIL --> [*] : 命中 → 原样回放首次失败结果
    note right of PROCESSING
        processing_expire_at 默认 = now + 60s
        heartbeat 每 10s 续期
        超时未续期 → 可被接管
        接管幂等键不变, 复用 canonical_items(R3)
    end note
```

### 1.3 `wms_diff_order` 差异单状态机（v2.0 新增，R6）

```mermaid
stateDiagram-v2
    [*] --> SHORT_PICK_PENDING : 确认后拣货发现实物不足/破损\n[reservation 仍 CONFIRMED, 不改其状态]
    SHORT_PICK_PENDING --> LOSS_PENDING : 判定盘亏/报损
    SHORT_PICK_PENDING --> RESTOCK_PENDING : 判定可补货(实物找回/补货到)
    LOSS_PENDING --> LOSS_DONE : 报损反向 flow(减总库存, 不动 available)\n+ 下游撤销事件(R5 跨系统幂等键)
    RESTOCK_PENDING --> RESTOCK_DONE : 补货 flow(available += 缺口)\n+ 下游补发/恢复事件
    LOSS_DONE --> [*] : 运营可见异常终态
    RESTOCK_DONE --> [*]
    note right of SHORT_PICK_PENDING
        绝不调用 release.lua, 不二次释放
        available 修复仅经 RESTOCK 路径
        差异单独立 CAS 状态机, 与 reservation 解耦
    end note
```

### 1.4 CAS 校验语义（v2.0 强化）
- 所有出 `PENDING` 迁移：`UPDATE ... WHERE id=? AND status='PENDING' AND version=?`
- `affected=1` → 迁移成功，执行后续副作用（confirm 不动 Redis；release 调 Lua 回加，失败走 R1 补偿）
- `affected=0` → **必须 `SELECT status, version, last_op` 细分**（H1）：
  - `status=CONFIRMED` → 返回 `ORDER_ALREADY_CONFIRMED`，放弃本次副作用
  - `status=RELEASED` → 返回 `ORDER_ALREADY_RELEASED`，放弃
  - 其它/异常 → `UNKNOWN_STATE`，告警 + 挂人工/补偿任务，**绝不盲试副作用**

---

## 2. 高并发预占核心时序图（v2.0：R3 排序 + R5 跨系统幂等 + R2 接管）

```mermaid
sequenceDiagram
    autonumer
    participant OMS
    participant API as InventoryReservationService
    participant IDL as wms_idempotent_log
    participant RSN as Redisson(lock)
    participant LUA as Redis(Lua, 主节点)
    participant MQ as RabbitMQ
    participant DB as DB(reservation/flow/compensate)

    OMS->>API: reserve(orderId, items, businessNo, idempotent_key)
    Note over API: R3: items 先按 skuId 全排序 → 生成 canonical KEYS 与 items_json\n(首次与重试序一致)
    API->>IDL: INSERT(idempotent_key, status=PROCESSING, processing_expire_at, owner_instance, heartbeat_at) [UNIQUE]
    alt 唯一冲突(已有记录)
        API->>IDL: SELECT status, result, processing_expire_at, canonical_items
        alt DONE_SUCCESS / DONE_FAIL
            IDL-->>API: 首次结果
            API-->>OMS: 原样回放(不重复扣减)
        else PROCESSING 且未过期
            IDL-->>API: 处理中
            API-->>OMS: PROCESSING_IN_PROGRESS(可稍后重试)
        else PROCESSING 且已过期(R2 接管)
            API->>IDL: CAS 抢占: UPDATE owner_instance, processing_expire_at WHERE status=PROCESSING AND owner_instance=旧
            alt 抢占成功
                API->>API: 继续执行(下方加锁+Lua), 复用 canonical_items
            else 抢占失败(已被他人接管)
                API-->>OMS: PROCESSING_IN_PROGRESS
            end
        end
    else 插入成功(首次)
        API->>RSN: tryLock(reservation:orderId)
        alt 加锁失败
            RSN-->>API: LOCK_TIMEOUT
            API->>IDL: UPDATE DONE_FAIL(LOCK_TIMEOUT)
            API-->>OMS: LOCK_TIMEOUT(可有限重试)
        else 加锁成功
            API->>IDL: 双检 SELECT(防并发双写)
            alt 已完成
                IDL-->>API: 已完成
                API-->>OMS: 原样回放
            else 仍 PROCESSING(自己持有)
                API->>LUA: EVALSHA reserve.lua(KEYS=排序后 stock:sku:{skuId}, ARGV=items_json+reservationId+idempotent_key+expireAt)
                Note over LUA: R3: 脚本内校验 KEYS[i] 必含 items[i].sku_id, 否则 fail\nR4: 只走主节点, 脑裂时 API 切保护模式
                alt 库存不足(S2 All-or-Nothing)
                    LUA-->>API: {code:STOCK_INSUFFICIENT, sku, need, have}
                    API->>IDL: UPDATE DONE_FAIL
                    API->>RSN: unlock
                    API-->>OMS: STOCK_INSUFFICIENT(整单失败, S3)
                else 全部扣减成功
                    LUA-->>API: {code:0, before[], after[], reservationId, flowId}
                    API->>IDL: UPDATE DONE_SUCCESS(含 canonical_items, 供重试复用)
                    API->>MQ: 发送预占成功事件
                    Note over API,MQ: R5: 消息体写死 eventId=bizKey=orderId:PREEMPT:businessNo\n+ reservationId + operationType + items\n下游以 bizKey 做 UNIQUE 幂等
                    alt MQ ACK
                        MQ-->>API: ACK
                    else MQ 发送失败(S15)
                        API->>DB: 写 MQ_RETRY_PENDING 补偿事件(原样保留 eventId, 禁重建)
                        Note over API: 不回滚 Redis(已扣减不可逆), 返回 OMS 成功\n补偿 Job 原样重发(复用首次 eventId)
                    end
                    API->>DB: 异步落库 reservation(PENDING, revert_applied=false) + flow(单向追加)
                    API->>RSN: unlock
                    API-->>OMS: 成功(reservationId)
                end
            end
        end
    end
```

### 2.1 v2.0 关键设计点
- **R3 排序**：items 按 `skuId` 全排序后同时生成 KEYS 与 items_json，首次结果落 `canonical_items`，重试复用同一序，杜绝 KEYS/items 错配。
- **R2 接管**：PROCESSING 超时可被原子抢占继续执行，扫表 Job 兜底清理超长孤儿。
- **R5 跨系统幂等**：MQ 消息体 `eventId`/`bizKey` 跨系统不变，下游 UNIQUE 幂等；补偿重发原样复用，禁重建。
- **R4 主节点**：Lua 只走主节点，脑裂由保护模式处理（见 §6）。

---

## 3. TTL 释放 vs 确认并发时序图（v2.0：R1 补偿 + H1 第三态）

```mermaid
sequenceDiagram
    autonumber
    participant C as confirm 请求
    participant T as TTL release 任务
    participant API as InventoryReservationService
    participant DB as wms_stock_reservation
    participant LUA as Redis(Lua, 主)
    participant CMP as wms_inventory_compensate

    Note over C,T: 预占到期的瞬间,两者同毫秒到达, version 均为 v1

    par 分支A: confirm 先 CAS 成功
        C->>API: confirm(orderId, idempotent_key=orderId:CONFIRM:出库批次号)
        API->>DB: UPDATE SET status='CONFIRMED', version=v1+1, last_op=CONFIRM WHERE id=? AND status='PENDING' AND version=v1
        DB-->>API: affected=1 (胜)
        API->>DB: 追加 flow(CONFIRM), 不动 available
        API-->>C: 成功
        T->>API: release(orderId, TTL, idempotent_key=orderId:RELEASE:TTL批次)
        API->>DB: UPDATE SET status='RELEASED'... WHERE id=? AND status='PENDING' AND version=v1
        DB-->>API: affected=0
        API->>DB: SELECT status, last_op  (H1 第三态识别)
        DB-->>API: status=CONFIRMED → ALREADY_CONFIRMED
        API-->>T: ORDER_ALREADY_CONFIRMED(放弃, 绝不回加 available)
    and 分支B: release 先 CAS 成功
        T->>API: release(orderId, TTL)
        API->>DB: UPDATE SET status='RELEASED', version=v1+1, last_op=RELEASE WHERE id=? AND status='PENDING' AND version=v1
        DB-->>API: affected=1 (胜)
        API->>LUA: EVAL release.lua(回加 available)
        alt Lua 回加成功
            LUA-->>API: ok
            API->>DB: SET revert_applied=true, 追加 flow(RELEASE)
            API-->>T: 释放成功
        else Lua 回加失败(R1 少回加)
            API->>CMP: 写 RELEASE_REVERT_PENDING 补偿事件(reservationId, items, SLA=now+60s)
            API->>DB: 追加 flow(RELEASE), revert_applied=false
            API-->>T: 已释放(回加延迟补偿, SLA 内补回)
            Note over CMP: 补偿 Job 幂等重试 Lua 回加 → 成功后置 revert_applied=true\n对账 Job 兜底校验 revert 一致性(只能兜底, 非主修复)
        end
        C->>API: confirm(orderId)
        API->>DB: UPDATE SET status='CONFIRMED'... WHERE id=? AND status='PENDING' AND version=v1
        DB-->>API: affected=0
        API->>DB: SELECT status, last_op  (H1)
        DB-->>API: status=RELEASED → ALREADY_RELEASED
        API-->>C: ORDER_ALREADY_RELEASED
    end
    note over API: H1: affected=0 必 SELECT 细分; UNKNOWN_STATE 告警 + 挂人工/补偿任务, 绝不盲试副作用
```

### 3.1 v2.0 防踩踏铁律（强化）
1. **CAS 是唯一仲裁点**（不变）。
2. **副作用严格后置**：release 的 Lua 回加只在 `affected=1` 后执行；`affected=0` 绝不回加。
3. **R1 补偿闭环**：`affected=1` 后 Lua 回加若失败，落 `RELEASE_REVERT_PENDING` 补偿事件 + `revert_applied=false`，补偿 Job 在 SLA（默认 60s）内幂等重试回加；对账 Job 兜底校验，**但不作为主修复路径**。
4. **H1 第三态**：`affected=0` 必 `SELECT` 细分，UNKNOWN 告警，杜绝"无人区"。
5. **幂等键区分操作**（S17 不变）。
6. **TTL 释放来源（S10）**：keyspace 通知为主 + 扫表兜底，两者都走同一 release 方法，由 CAS 去重；释放带限速与抖动（H3）。

---

## 4. 核心 Lua 脚本逻辑契约（v2.0：R3 防御校验 + R4 主节点）

### 4.1 预占 Lua（`reserve.lua`）—— All-or-Nothing + KEYS 防御校验

**入参**
- `KEYS[i]`：`stock:sku:{sku_id}`，**已由接口层按 skuId 排序生成**。
- `ARGV`：`reservation_id`、`idempotent_key`、`expire_at`、`items_json`（`[{sku_id, qty}]`，序与 KEYS 一致）。

**出参**（同 v1.0：`code`/`insufficient`/`reservation_id`/`flow_id`/`items[before/after]`）

**伪代码（v2.0 增 R3 校验）**
```lua
-- reserve.lua  (R4: 仅在主节点执行)
local reservation_id = ARGV[1]
local idempotent_key = ARGV[2]
local expire_at = tonumber(ARGV[3])
local items = cjson.decode(ARGV[4])

-- R3 防御性校验: KEYS[i] 必须包含对应 items[i].sku_id, 否则直接 fail(防错配超卖)
for i, it in ipairs(items) do
    local expected_key = 'stock:sku:' .. it.sku_id
    if KEYS[i] ~= expected_key then
        return cjson.encode({ code = 2, err = 'KEYS_ORDER_MISMATCH', i = i, expected = expected_key, got = KEYS[i] })
    end
end

-- 第一遍: 预检查, 不修改任何 key (All-or-Nothing)
local before = {}
for i, it in ipairs(items) do
    local avail = tonumber(redis.call('GET', KEYS[i]) or '0')
    if avail < it.qty then
        return cjson.encode({ code = 1, insufficient = { sku_id = it.sku_id, need = it.qty, have = avail }, reservation_id = reservation_id })
    end
    before[i] = { sku_id = it.sku_id, before = avail, qty = it.qty }
end

-- 第二遍: 全部充足, 原子扣减 + 记录
local result_items = {}
for i, it in ipairs(items) do
    local after = redis.call('DECRBY', KEYS[i], it.qty)
    result_items[i] = { sku_id = it.sku_id, before = before[i].before, after = after, qty = it.qty }
end

local rkey = 'reservation:' .. reservation_id
redis.call('HSET', rkey, 'status', 'PENDING', 'idempotent_key', idempotent_key, 'items', ARGV[4])
redis.call('EXPIREAT', rkey, expire_at)   -- + 随机抖动由调用方传入(H3)
return cjson.encode({ code = 0, reservation_id = reservation_id, flow_id = 'F'..reservation_id, items = result_items })
```

### 4.2 释放回加 Lua（`release.lua`）—— 仅 CAS 成功后调用，补偿 Job 复用
```lua
-- release.lua  (仅 affected=1 路径或 R1 补偿 Job 调用)
local reservation_id = ARGV[1]
local items = cjson.decode(ARGV[2])   -- 复用首次 canonical_items(R3), 序与 KEYS 一致
for i, it in ipairs(items) do
    -- R3 防御校验同样适用
    if KEYS[i] ~= 'stock:sku:' .. it.sku_id then
        return cjson.encode({ code = 2, err = 'KEYS_ORDER_MISMATCH', i = i })
    end
    redis.call('INCRBY', KEYS[i], it.qty)   -- 回加 available
end
redis.call('HSET', 'reservation:'..reservation_id, 'status', 'RELEASED')
return cjson.encode({ code = 0, reservation_id = reservation_id, items = items })
```

### 4.3 脚本执行约束（v2.0 强化）
- `EVALSHA` 执行，预加载 script sha。
- **R4：库存 Lua 只走 Redis 主节点，禁止读写分离**；客户端配置 `READONLY=false`，故障见 §6 保护模式。
- 脚本内禁外部交互；超时由 `lua-time-limit` + 客户端读超时双重保护，超时按失败处理（release 走 R1 补偿）。

---

## 5. 核心接口与异常码定义（v2.0）

### 5.1 `InventoryReservationService` 方法签名
```java
public interface InventoryReservationService {
    /** 预占(All-or-Nothing, 整单失败). idempotent_key = orderId:PREEMPT:businessNo(OMS下单号) */
    R<ReservationResult> reserve(ReservationRequest req);
    /** 确认(全量, PENDING→CONFIRMED, CAS). idempotent_key = orderId:CONFIRM:businessNo(出库批次号) */
    R<ConfirmResult> confirm(ConfirmRequest req);
    /** 释放(取消/超时/缺货, PENDING→RELEASED, CAS, 回加 available). idempotent_key = orderId:RELEASE:businessNo */
    R<ReleaseResult> release(ReleaseRequest req);
    /** 确认后缺货补偿(R6): 触发差异单, 不改 reservation 状态 */
    R<DiffOrderResult> reportShortPick(ShortPickRequest req);
    /** 批量释放(H2): 波次级聚合同 SKU 批量回加 */
    R<BatchReleaseResult> batchRelease(BatchReleaseRequest req);
}
```

### 5.2 请求/响应（v2.0 增量字段）
- `ReservationRequest` 增 `items`（接口层已按 skuId 排序）；响应 `ReservationResult.items` 即 canonical 序，落幂等日志供重试复用。
- `ReleaseRequest` 增 `reason`(CANCEL/TIMEOUT/DAMAGE/BATCH)、`batch_id`（H2 批量释放用）。
- MQ 消息体（R5）固定字段：`eventId`、`bizKey`、`reservationId`、`operationType`、`items`、`timestamp`；`eventId == bizKey == orderId:operationType:businessNo`。

### 5.3 异常码（v2.0 新增标 †）
| 异常码 | 含义 | 触发 | 调用方建议 |
|---|---|---|---|
| `STOCK_INSUFFICIENT` | 库存不足（整单失败） | Lua 预检不足 | 回 OMS 缺货明细，整单不重试 |
| `IDEMPOTENT_HIT` | 幂等命中已完成 | DONE_SUCCESS/DONE_FAIL | 原样回放，不重试 |
| `PROCESSING_IN_PROGRESS` † | 幂等记录处理中未过期 | PROCESSING 且未超时 | 稍后重试（R2） |
| `CAS_CONFLICT` | CAS affected=0 已细分识别 | H1 SELECT 后已知状态 | 按 ALREADY_* 放弃 |
| `ORDER_ALREADY_CONFIRMED` | release 时状态已 CONFIRMED | H1 | 放弃释放 |
| `ORDER_ALREADY_RELEASED` | confirm 时状态已 RELEASED | H1 | 告知上层已超时释放 |
| `UNKNOWN_STATE` † | affected=0 且 SELECT 状态异常 | H1 第三态 | 告警 + 挂人工，不重试 |
| `RESERVATION_NOT_FOUND` | 预占单不存在 | confirm/release 找不到 | 告警人工介入 |
| `LOCK_TIMEOUT` | Redisson 加锁超时 | tryLock 超时 | 有限重试，超出返限流 |
| `LUA_EXEC_FAIL` | Lua 执行失败/超时 | Lua 异常 | release 走 R1 补偿；reserve 走失败 |
| `RELEASE_REVERT_DEFERRED` † | 回加延迟补偿 | R1 Lua 回加失败 | 已释放，SLA 内补回，可查询 revert_applied |
| `KEYS_ORDER_MISMATCH` † | Lua KEYS/items 错配 | R3 防御校验失败 | 系统级错误，告警，不重试（代码 bug） |
| `PROTECTIVE_MODE_ON` † | Redis 脑裂保护模式 | R4 检测到主从切换/续约失败激增 | 限流/降级，告知上游稍后重试 |
| `COMPENSATE_DEFERRED` | MQ 已暂存待补偿 | S15/R5 | 返回 OMS 成功，补偿 Job 异步重发 |

> 可重试：`LOCK_TIMEOUT`/`PROTECTIVE_MODE_ON`/`PROCESSING_IN_PROGRESS`；不可重试：`STOCK_INSUFFICIENT`/`IDEMPOTENT_HIT`/`KEYS_ORDER_MISMATCH`/`UNKNOWN_STATE`。

### 5.4 幂等键组成规约（v2.0 不变 + R5 跨系统）
```
idempotentKey = orderId + ":" + operationType + ":" + businessNo
  operationType ∈ { PREEMPT, CONFIRM, RELEASE }
MQ 消息 eventId = bizKey = idempotentKey  (R5: 跨系统同键)
下游(OMS/履约) 以 bizKey 做 UNIQUE 幂等, 补偿重发复用首次 eventId, 禁重建
```
> **编码前置条件**：下游幂等对齐为 R5 的硬前置，未对齐不得进入 T1 编码联调。

---

## 6. Redis 脑裂保护模式（v2.0 新增，R4）

### 6.1 铁律
- **库存 Lua 只走 Redis 主节点，禁止任何读写分离**；客户端 `READONLY=false`。
- Redisson 锁**降级为协调器**（减少并发，非正确性保证）；正确性以 `wms_stock_reservation` 唯一记录 + `wms_inventory_flow` 单向流水 + 对账闭环兜底。

### 6.2 保护模式触发条件（任一命中即切）
1. Redis 主从切换事件 / Sentinel failover；
2. Redisson 锁续约失败率 > 阈值（如 5%/分钟）；
3. Lua 执行延迟 P99 > 阈值；
4. fencing 失效告警（二期 fencing token 上线后）。

### 6.3 保护模式行为
- 热点 SKU 预占**暂停或串行化**（按 SKU 维度限流）；
- 全局预占令牌桶降级（吞吐降至安全水位）；
- 已进行中的预占继续完成，新请求排队/限流；
- `PROTECTIVE_MODE_ON` 异常码返回上游。

### 6.4 退出条件
- 主从稳定窗口（如连续 5 分钟无切换 + 续约失败率归零）后，逐步恢复吞吐；
- 退出后对账 Job 立即跑一轮，校正脑裂窗口内的不一致（S19 对账兜底）。

> R4 不引入分布式事务、不依赖 Redis 强一致；脑裂窗口内极小概率超卖由对账 + R6 差异单 + 人工兜底收敛（与 S19 拍板一致）。

---

## 7. 确认后缺货补偿协议（v2.0 新增，R6）

### 7.1 核心原则
- **绝不打开 `CONFIRMED → RELEASED` 回退**（reservation 主状态机 CONFIRMED 为终态）。
- 确认后拣货发现实物不足/破损 → 触发 `wms_diff_order` 差异单，与 reservation 解耦。
- `available` 修复**仅经 RESTOCK 路径**（补货 flow），**绝不调用 release.lua 二次释放**。

### 7.2 协议链路
1. 拣货员上报缺货/破损 → `reportShortPick` → 建 `wms_diff_order`(SHORT_PICK_PENDING)，reservation 仍 CONFIRMED 不变。
2. 运营判定：
   - **盘亏/报损** → LOSS_PENDING → LOSS_DONE：写反向 flow（减总库存，不动 available）+ 发下游撤销事件（R5 跨系统 eventId）。
   - **可补货** → RESTOCK_PENDING → RESTOCK_DONE：补货 flow（`available += 缺口`）+ 发下游补发/恢复事件。
3. 运营可见异常终态（LOSS_DONE/RESTOCK_DONE），可追溯。

### 7.3 防二次释放
- 差异单状态机独立 CAS，**任何路径都不调用 `release.lua`**；
- `available` 只在 RESTOCK_DONE 增加，且增量 = 差异缺口（已确认未发的量）；
- 对账 Job 校验：差异单与 reservation/flow 的 available 变动一致，无悬空。

---

## 8. 批量释放协议（v2.0 新增，H2）

### 8.1 协议
- 波次取消（S12）不再逐单 CAS+Lua，改为：
  1. **批量标记**：波次内所有 PENDING reservation 批量置 `batch_release_id`（status 仍 PENDING，加标记）；
  2. **聚合回加**：按波次聚合同 SKU 总量，**单 Lua 脚本批量 INCRBY**（一次 Redis 往返）；
  3. **分批落库**：分片补偿任务分批 CAS `PENDING→RELEASED` + 追加 flow，限制单批次 N 单（如 200）+ 批间间隔。
- 已 CONFIRMED 的子单跳过（不被波次取消波及）。

### 8.2 性能与限流
- 聚合后 Redis 往返从 O(订单数) 降至 O(SKU 种类数)；
- DB 更新分批，避免长事务与大批量锁；
- 批量释放复用 R1 补偿机制：批量 Lua 回加失败 → 落 `RELEASE_REVERT_PENDING` 补偿事件分片重试。

---

## 9. TTL 防雪崩（v2.0 新增，H3）

### 9.1 抖动
- `expire_at = base_ttl + random_jitter(±10%)`，避免同时到期；
- 热点波次/大促活动**单独拉长 TTL 或梯度过期**（如分 3 档到期窗口）。

### 9.2 扫表分片
- 定时扫表按 `expire_at` 时间窗 + 分页 + 分片（如按 reservation_id hash 分 N 片）并行释放，每片独立限速。

### 9.3 限速与背压
- 释放 Job 带令牌限速器（如 max 500 释放/秒）；
- 背压阈值：补偿队列深度超阈值 → 暂停 keyspace 通知消费，降级为扫表慢释放，避免二次雪崩打爆补偿系统；
- keyspace 通知消费亦有限速，防止通知风暴。

---

## 10. 与 T0-1 宪法合规映射（v2.0）

| 宪法 | v2.0 落点 |
|---|---|
| C1 禁行锁扣减 | §2/§4 Redisson 锁 + Lua + TransactionTemplate；R4 锁降级为协调器 |
| C2 禁大事务 | §2/§3/§8 MQ/Redis 均不在 @Transactional，异步落库 + 分批 |
| C3 flow 不可变 | §2/§3/§7/§8 flow 单向追加（含 R6 反向报损 flow） |
| C4 对账真源 | flow 为真源；R1 对账兜底 revert 一致性；R4 退出保护模式跑对账 |
| C5 幂等 | §2 R2 接管 + §5.4 复合键 + R5 跨系统键 |
| C6 ES 不持真值 | 本模块不涉 ES |
| A1/A2 AI 旁路 | 纯交易链路，无 AI |
| O1 可观测 | revert_applied 未补回数/补偿事件积压/CAS 冲突数/UNKNOWN_STATE/保护模式触发/释放限速背压 全埋点 |

---

## 11. 红军审查回应矩阵

| 编号 | 等级 | 攻击点 | 处理结果 | 落点 |
|---|---|---|---|---|
| R1 | P0 | release 少回加 | ✅ 已修复：`RELEASE_REVERT_PENDING` 补偿事件 + `revert_applied` 标记 + 补偿 Job 幂等重试 + SLA 60s + 对账降为兜底 | §0.2/§1.1/§3/§5.3 |
| R2 | P0 | 幂等 PROCESSING 孤儿态 | ✅ 已修复：`processing_expire_at`/`owner_instance`/`heartbeat_at` + 超时原子接管 + 扫表清理 Job + 独立幂等状态机 | §0.2/§1.2/§2/§5.3 |
| R3 | P0 | Lua KEYS 顺序错配 | ✅ 已修复：接口层按 skuId 排序生成 canonical KEYS+items + Lua 内防御校验 `KEYS[i]` 必含 sku_id + 首次结果落标准序 | §2/§4/§5.3 |
| R4 | P0 | S19 脑裂绕过 All-or-Nothing | ✅ 已修复：Lua 只走主节点禁读写分离 + 保护模式(限流/串行/暂停热点) + 锁降级为协调器 + 对账闭环兜底 | §4.3/§6 |
| R5 | P0 | 补偿重发 MQ 下游幂等未封口 | ✅ 已修复：MQ 体写死 eventId/bizKey/reservationId/operationType + 下游同键 UNIQUE + 重发复用禁重建 + 列编码前置条件 | §2/§5.2/§5.4 |
| R6 | P0 | CONFIRMED 后缺货无闭环 | ✅ 已修复：独立差异单状态机 + 反向流水 + 下游撤销/补发事件 + 运营异常终态；**CONFIRMED→RELEASED 绝不打开** | §1.3/§7 |
| H1 | P1 | affected=0 第三态 | ✅ 已修复：affected=0 必 SELECT 细分 ALREADY_CONFIRMED/ALREADY_RELEASED/UNKNOWN_STATE，UNKNOWN 告警挂人工 | §1.4/§3/§5.3 |
| H2 | P1 | 波次逐单释放性能塌陷 | ✅ 已修复：批量释放协议(聚合同 SKU 批量 INCRBY + 分片补偿分批 + 节奏限制) | §8 |
| H3 | P1 | TTL 雪崩 | ✅ 已修复：随机抖动 + 扫表分片/分页/时间窗 + 释放限速器+背压 + 热点梯度过期 | §9 |

> **P2（二期优化，本次不实现）**：对账回放灰度开关、旁路演练脚本、热点 SKU 分桶模型、fencing token（R4 二期）。

---

## 12. 下游与编码前置条件（进入 T1 前必须满足）

1. **R5 下游幂等对齐**：OMS/履约侧以 `bizKey` 建 UNIQUE 幂等表，否则不得联调。
2. **R4 保护模式开关**：限流/串行/暂停热点的开关与监控告警先就位。
3. **补偿 Job 与对账 Job**：`RELEASE_REVERT_PENDING`/`MQ_RETRY_PENDING`/幂等孤儿扫表 三类 Job 先建框架。
4. **差异单表 `wms_diff_order`**：与 reservation 解耦的独立状态机先落库。

满足上述前置条件后，v2.0 可进入 T1 编码实现阶段。

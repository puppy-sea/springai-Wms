# 卡片 11：事件溯源 + 状态机引擎

> WMS-AI 学习文档 · 卡片 11
> 路径：study/card-11-event-sourcing-state-machine.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

传统 WMS 的状态流转长这样：
```java
if (status == 1) {
    if (action == "CONFIRM") {
        status = 3;
    } else if (action == "RELEASE") {
        status = 4;
    }
} else if (status == 3) {
    // CONFIRMED 不能 RELEASE，但新人不知道，写了 status = 4 → bug
}
```

问题：
1. **硬编码**——每加一个状态/动作要改代码、发版
2. **没有审计**——谁改了状态？什么时候改的？为什么改？查不到
3. **bug 难重演**——出了问题想回放"这个 SKU 经历了什么操作"，传统日志不够完整

### 我们的解法

**两个东西**：
1. **配置化状态机**：把"什么状态可以转到什么状态"放在数据库表里，不写死在代码里
2. **事件溯源**：所有操作记流水（单向追加不可变），当前状态 = 流水回放投影

---

## 二、专业解析

### 2.1 状态机引擎

**白话文**：传统代码用 `if-else` 判断状态迁移合法性——代码写死、加状态要发版。改成"配置表驱动"——把迁移规则放数据库，引擎加载后自动校验。

**专业解读**：
- **配置驱动 vs 硬编码**：配置可在线修改（加个状态迁移规则不用发版）；硬编码要改代码发版
- **校验逻辑集中**：所有状态迁移走 `StateMachineEngine.validate()`，不走散落的 if-else
- **缓存**：启动时加载到内存 `ConcurrentHashMap`，查询 O(1)

### 2.2 事件溯源

**白话文**：每扣一次/加一次库存记一条流水（不可改不可删），当前库存 = 最新一条流水的 after 值。想看历史 → 回放流水。

**专业解读**：
- **Event Store** = `wms_inventory_flow` 表（C3 宪法：单向追加不可变）
- **Projection** = 从 flow 回放重建当前状态（`EventProjectionService`）
- **可审计**：每个 SKU 的完整操作历史可查
- **可回放** = `replayHistory(skuId, N)` 回放最近 N 条 flow

### 2.3 宪法

```
C3【流水不可变】wms_inventory_flow 单向追加，不 update / 不 delete。
当前状态 = 流水投影。
```

---

## 三、代码实现 + 逐行解析

### 3.1 状态机配置表（wms_state_config）

**文件位置**：`RuoYi-Vue-Plus-5.X/script/sql/wms_state_machine.sql`

```sql
CREATE TABLE wms_state_config (
  id bigint PRIMARY KEY,
  entity_type varchar(32),      -- RESERVATION / OUTBOUND_ORDER / DIFF_ORDER / WAVE
  from_status int,               -- 源状态
  to_status int,                 -- 目标状态
  action varchar(32),            -- 触发动作（PREEMPT/CONFIRM/RELEASE/...）
  guard_condition varchar(500), -- 守卫条件（SpEL 表达式，MVP 不实现求值）
  description varchar(200),
  enabled tinyint DEFAULT 1
);

-- 预置 17 条迁移规则
INSERT INTO wms_state_config VALUES
(1, 'RESERVATION', 0, 1, 'PREEMPT', ...),     -- 初始化→预占成功
(3, 'RESERVATION', 1, 3, 'CONFIRM', ...),      -- 预占成功→已确认
(4, 'RESERVATION', 1, 4, 'RELEASE', ...),     -- 预占成功→已释放
-- ... 14 more
```

**白话文**：这张表说清了"每个实体的每个状态能做什么操作转到哪个新状态"。比如预占单在"预占成功(1)"状态可以做"CONFIRM"转到"已确认(3)"，但不能做"SHIP"（没这个配置 = 非法迁移）。

### 3.2 StateMachineEngine.java（状态机引擎）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/statemachine/StateMachineEngine.java`

```java
@Component
public class StateMachineEngine {

    private final Map<String, Integer> transitionCache = new ConcurrentHashMap<>();

    // 启动时加载所有配置到内存
    public void init() {
        List<WmsStateConfig> configs = stateConfigMapper.selectList(
            new LambdaQueryWrapper<WmsStateConfig>().eq(WmsStateConfig::getEnabled, 1));
        for (WmsStateConfig config : configs) {
            // key = "RESERVATION:1:CONFIRM" → value = 3
            String key = buildKey(config.getEntityType(), config.getFromStatus(), config.getAction());
            transitionCache.put(key, config.getToStatus());
        }
        log.info("state machine engine init, kv {}", LogKv.kv("transitions", transitionCache.size()));
    }

    // 校验状态迁移是否合法
    public int validate(String entityType, int fromStatus, String action) {
        String key = entityType + ":" + fromStatus + ":" + action;
        Integer toStatus = transitionCache.get(key);
        if (toStatus == null) {
            throw new ServiceException(String.format(
                "非法状态迁移: entity=%s from=%d action=%s", entityType, fromStatus, action));
        }
        return toStatus;
    }
}
```

**白话文**：
1. 启动时把 17 条迁移规则加载到内存（key = "实体:源状态:动作" → value = 目标状态）
2. 别人问"预占单在状态 1 做 CONFIRM 合法吗？"→ 查 cache → 返回 3（合法，转已确认）
3. 别人问"预占单在状态 3 做 RELEASE 合法吗？"→ 查 cache → 没有这个 key → 抛异常（非法！已确认不能释放）

**专业解读**：
- `ConcurrentHashMap` 线程安全缓存 → 查询 O(1)
- `init()` 在启动时加载一次 → 不需要每次查数据库
- `guard_condition` 字段留了但 MVP 不实现 → 未来可以加 SpEL 表达式（如"只有 version 匹配才允许迁移"）

### 3.3 EventProjectionService.java（事件溯源投影）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/statemachine/EventProjectionService.java`

```java
@Component
public class EventProjectionService {

    private final WmsInventoryFlowMapper flowMapper;

    // 从 flow 回放重建某 SKU 的当前 available
    public int projectAvailable(Long skuId) {
        WmsInventoryFlow latest = flowMapper.selectOne(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .orderByDesc(WmsInventoryFlow::getId)
                .last("LIMIT 1"));
        if (latest == null || latest.getAfterAvailableQty() == null) return 0;
        return latest.getAfterAvailableQty();
    }

    // 重建完整状态快照
    public Map<String, Object> projectFullState(Long skuId) {
        WmsInventoryFlow latest = ...;  // 最新一条 flow
        Map<String, Object> state = new HashMap<>();
        state.put("available", latest.getAfterAvailableQty());
        state.put("total", latest.getAfterTotalQty());
        state.put("lastFlowId", latest.getId());
        state.put("lastFlowTime", latest.getCreateTime());
        state.put("flowCount", flowCount);  // 总流水量（审计用）
        return state;
    }

    // 回放历史（审计/调试）
    public List<WmsInventoryFlow> replayHistory(Long skuId, int limit) {
        return flowMapper.selectList(...);
    }
}
```

**白话文**：
1. `projectAvailable(skuId)` → 查这个 SKU 最新一条流水，after_available 就是当前可用量
2. `projectFullState(skuId)` → 重建完整快照（可用量 + 总量 + 最后流水 ID + 流水总数）
3. `replayHistory(skuId, N)` → 回放最近 N 条流水（审计用，看这个 SKU 经历了什么）

**专业解读**：
- **为什么 latest flow 的 after_available 就是当前值**：每条 flow 记录的是"操作后的快照"（before + after），最新一条的 after = 最新状态
- **为什么不需要遍历所有 flow 累加**：因为 flow 记的是"快照"（绝对值），不是"增量"（相对值）。如果是增量，需要从第一条累加到最后一条。
- `flowCount` = 审计指标——如果某 SKU 有 10000 条 flow 但只有 10 条预占，说明异常

### 3.4 StateMachineController.java（管理端点）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/StateMachineController.java`

```java
@GetMapping("/transitions")
public R<List<?>> transitions(@RequestParam String entityType) {
    return R.ok(engine.getTransitions(entityType));
}

@GetMapping("/project")
public R<Map<String, Object>> project(@RequestParam Long skuId) {
    return R.ok("操作成功", projectionService.projectFullState(skuId));
}

@GetMapping("/replay")
public R<List<?>> replay(@RequestParam Long skuId, @RequestParam(defaultValue = "10") int limit) {
    return R.ok("操作成功", projectionService.replayHistory(skuId, limit));
}
```

**白话文**：
- 查状态机配置："预占单有哪些合法迁移？" → `GET /wms/state-machine/transitions?entityType=RESERVATION`
- 重建库存状态："SKU 1 的当前状态是什么？" → `GET /wms/state-machine/project?skuId=1`
- 审计回放："SKU 1 最近经历了什么操作？" → `GET /wms/state-machine/replay?skuId=1&limit=10`

---

## 四、传统 vs 我们的对比

| 维度 | 传统硬编码 | 我们（配置 + 事件溯源） |
|---|---|---|
| 加状态迁移 | 改代码 + 发版 | 改数据库配置（不需发版） |
| 状态校验 | 散落在各方法 if-else | 统一走 `StateMachineEngine.validate()` |
| 审计 | 查日志（可能丢失） | 查 `wms_inventory_flow`（不可变） |
| 回放 | 不可能 | `replayHistory()` 从 flow 重建 |
| 崩溃恢复 | 重建数据库状态（难） | 从 flow 投影重建（`projectFullState`） |

---

## 五、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| C3 flow 不可变 | flow 单向追加（事件存储） |
| C1 禁行锁 | 状态校验用内存缓存（不锁数据库行） |

---

## 六、如何验证

```bash
# 查看预占状态机配置
curl http://127.0.0.1:8080/wms/state-machine/transitions?entityType=RESERVATION

# flow 回放重建 SKU 1 当前库存
curl http://127.0.0.1:8080/wms/state-machine/project?skuId=1

# 审计回放
curl http://127.0.0.1:8080/wms/state-machine/replay?skuId=1&limit=5
```

---

## 七、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| wms_state_machine.sql | `RuoYi-Vue-Plus-5.X/script/sql/` | 状态机配置表 DDL + 17 条预置规则 |
| WmsStateConfig.java | `ruoyi-wms/src/main/java/org/dromara/wms/domain/` | 配置实体 |
| StateMachineEngine.java | `ruoyi-wms/src/main/java/org/dromara/wms/statemachine/` | 引擎（缓存 + validate） |
| EventProjectionService.java | `ruoyi-wms/src/main/java/org/dromara/wms/statemachine/` | 事件溯源投影 |
| StateMachineController.java | `ruoyi-wms/src/main/java/org/dromara/wms/controller/` | 3 个管理端点 |

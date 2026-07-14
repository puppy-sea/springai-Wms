# Handoff T1-2-H1：WMS 模块 1 基础设施基座

> 阶段：T1-2（核心预占服务）第 1 个 handoff
> 产物类型：实现任务包（handoffs/）
> 日期：2026-07-08
> 上游设计：`designs/T0-2-module1-core-transaction.md` v2.0、`specs/T0-1-project-boundary.md` v2
> 上游 DDL：`RuoYi-Vue-Plus-5.X/script/sql/wms.sql` + `wms_v2_patch.sql`
> 执行者：Claude Code（实现侧）
> 状态：**待执行**

---

## 0. 一句话目标

搭建 WMS 模块 1 的**基础设施基座**（DDL 补齐 + 工程模块 + 异常错误码 + Redis/Lua 封装 + 核心实体/Mapper + 幂等基座），为 Handoff-2 的 reserve/confirm/release 业务编排铺路。本 handoff **不含任何出库预占业务逻辑**。

---

## 1. MUST DO（必须完成）

### 1.1 DDL 与配置
- [ ] 在 live DB（`monitor-admin@localhost:13306`）执行 `script/sql/wms_v2_patch.sql`，确认 16 张 wms 表字段/索引齐全（重点核对 `wms_stock_reservation.version/revert_applied/release_event_id/last_op`、`wms_idempotent_log` 的 4 个 R2 字段 + `uk_idempotent_key` UNIQUE、两张新表 `wms_inventory_compensate`/`wms_diff_order` 存在）。
- [ ] 修改 `ruoyi-admin/src/main/resources/application.yml`，把 16 张 wms 表加入 `tenant.excludes`：
  `wms_warehouse, wms_area, wms_location, wms_product_category, wms_product, wms_sku, wms_inventory, wms_inventory_detail, wms_inventory_flow, wms_inventory_lock, wms_outbound_order, wms_outbound_order_item, wms_idempotent_log, wms_stock_reservation, wms_inventory_compensate, wms_diff_order`

### 1.2 新建 Maven 模块 `ruoyi-wms`
- [ ] 在 `ruoyi-modules/` 下新建 `ruoyi-wms` 子模块（参考 `ruoyi-system` 结构），注册到 `ruoyi-modules/pom.xml` 的 `<module>`。
- [ ] `ruoyi-admin/pom.xml` 引入 `ruoyi-wms` 依赖。
- [ ] 模块包根：`org.dromara.wms`，分层遵循若依：`controller / domain(bo+vo) / mapper / service(Ixxx+impl) / common / redis / domain`。
- [ ] 该模块只依赖 `ruoyi-common-core`、`ruoyi-common-mybatis`、`ruoyi-common-redis`、`ruoyi-common-satoken`、`ruoyi-common-web`（**不引 spring-ai / amqp / elasticsearch / canal**）。

### 1.3 异常与错误码基座
- [ ] `org.dromara.wms.common.exception.ReservationErrorCode` 枚举，含 v2.0 §5.3 全部码：
  `STOCK_INSUFFICIENT / IDEMPOTENT_HIT / PROCESSING_IN_PROGRESS / CAS_CONFLICT / ORDER_ALREADY_CONFIRMED / ORDER_ALREADY_RELEASED / UNKNOWN_STATE / RESERVATION_NOT_FOUND / LOCK_TIMEOUT / LUA_EXEC_FAIL / RELEASE_REVERT_DEFERRED / KEYS_ORDER_MISMATCH / PROTECTIVE_MODE_ON / COMPENSATE_DEFERRED`
  每项含 `code`（int）与 `msg`，可重试/不可重试分类标注。
- [ ] `org.dromara.wms.common.exception.WmsException extends ServiceException`，构造 `WmsException(ReservationErrorCode)`，全局异常处理天然兼容（底盘已围绕 ServiceException）。

### 1.4 Redis / Lua 基座（高价值，非 CRUD）
- [ ] Lua 脚本文件 `src/main/resources/lua/reserve.lua` 与 `release.lua`，严格按 v2.0 §4 契约：All-or-Nothing 两遍循环 + **R3 防御校验**（`KEYS[i]` 必须等于 `stock:sku:{items[i].sku_id}`，否则返回 `KEYS_ORDER_MISMATCH`）+ 出参含 `before/after`。
- [ ] `org.dromara.wms.redis.InventoryLuaExecutor`：基于 `RedissonClient.getScript(RScript.Mode.READ_WRITE)` 封装 `EVALSHA`，加载 reserve.lua/release.lua，**禁用 RedisTemplate**（与 Lock4j 同客户端，满足宪法 C1 + 编码规范拍板）。
- [ ] `org.dromara.wms.common.utils.InventoryKeys`：items 按 `skuId` 全排序，同时生成 `KEYS[]` 与 `items_json`（canonical 序），供重试复用（R3）。

### 1.5 核心实体 + Mapper + XML
- [ ] 实体（`@TableName`、`@TableId(ASSIGN_ID)`、`@TableField`、逻辑删除 `@TableLogic`）：
  `WmsStockReservation` / `WmsOutboundOrder` / `WmsOutboundOrderItem` / `WmsInventory` / `WmsInventoryFlow` / `WmsIdempotentLog` / `WmsInventoryCompensate` / `WmsDiffOrder`（8 个，字段严格对齐 DDL，含 v2_patch 补的列）。
- [ ] Mapper 继承 `BaseMapperPlus`，放在 `org.dromara.wms.mapper`。
- [ ] XML 放 `src/main/resources/mapper/wms/`，**复杂 SQL 写 XML**（编码规范）：
  - `WmsStockReservationMapper.xml`：行级 CAS `UPDATE ... SET reservation_status=?, version=version+1, last_op=? WHERE id=? AND reservation_status=? AND version=?`
  - `WmsOutboundOrderMapper.xml`：订单级 CAS `UPDATE ... SET order_status=?, version=version+1 WHERE id=? AND order_status=? AND version=?`
  - `WmsIdempotentLogMapper.xml`：INSERT（命中 UNIQUE 冲突由 Service 捕获）+ 接管 CAS `UPDATE ... SET owner_instance=?, processing_expire_at=? WHERE idempotent_key=? AND process_status=1 AND owner_instance=?`（R2，本 handoff 只写 SQL，接管编排逻辑放 Handoff-3）

### 1.6 幂等基座
- [ ] `IIdempotentService` / `IdempotentServiceImpl`：
  - `tryInsert(idempotentKey, bizNo, bizType)`：INSERT 一条 `process_status=1(处理中)` + `processing_expire_at=now+60s` + `owner_instance` + `heartbeat_at`，捕获 UNIQUE 冲突（`uk_idempotent_key`）→ 返回"已有记录"。
  - `loadExisting(idempotentKey)`：查回 `process_status/result_code/result_msg/canonical_items/processing_expire_at/owner_instance`。
  - `markSuccess(key, resultCode, resultMsg, canonicalItems)` / `markFail(...)`：UPDATE 落结果。
  - **R2 接管编排（超时抢占+心跳续期+扫表清理）本 handoff 不实现**，只把字段读写接口留好，Handoff-3 填编排。

### 1.7 冒烟验证（自验）
- [ ] ruoyi-admin 启动无报错（租户 excludes 生效、wms 模块加载、Mapper 扫描到）。
- [ ] Lua `EVALSHA` 加载成功（启动时预加载 sha 并日志打印）。
- [ ] 实体 insert/selectById 走通（任意一张表造一条数据）。
- [ ] CAS UPDATE 单测：同 version 二次 UPDATE 返回 affected=0。

---

## 2. MUST NOT DO（禁止）

- ❌ **不实现 reserve/confirm/release 业务编排**（InventoryReservationService 的三个方法本 handoff 不写业务体，Handoff-2）。
- ❌ 不引入 `spring-ai` / `spring-boot-starter-amqp` / elasticsearch / canal 依赖（本 handoff 仅 Redis+DB）。
- ❌ 不写 MQ 发送（S15 补偿链 Handoff-3）。
- ❌ 不实现 R2 接管编排 / 补偿 Job / 对账 Job（Handoff-3/4）。
- ❌ 不实现 R4 脑裂保护模式（Handoff-3）。
- ❌ 不实现 R6 差异单业务流转（只建实体+表，Handoff-3）。
- ❌ 不用 `RedisTemplate`/`DefaultRedisScript`（用 `RedissonClient` RScript）。
- ❌ 不在 `@Transactional` 中包裹 Redis/Lua 调用。
- ❌ 不脑补表结构——实体字段严格对齐 `wms.sql` + `wms_v2_patch.sql`，缺列先提质疑不要自补。
- ❌ 不把实体/Mapper 作为"亮点交付"——它们是底座，本 handoff 的含金量在 Lua/CAS/异常/幂等基座。

---

## 3. 输入与约束

### 3.1 输入产物
- `designs/T0-2-module1-core-transaction.md` v2.0（§0.2 表字段、§4 Lua 契约、§5.3 异常码、§5.4 幂等键）
- `specs/T0-1-project-boundary.md` v2（宪法 C1-C8 / F1-F2 / O1）
- `RuoYi-Vue-Plus-5.X/script/sql/wms.sql` + `wms_v2_patch.sql`
- 真实底盘事实见 memory `project-stack-reality` / `wms-tables-ddl`

### 3.2 必须遵守的宪法与规范
- **C1** 禁行锁扣减 → 本 handoff 的 Lua/Redisson 封装即为此基座
- **C2** 禁 @Transactional 包 Redis/MQ → Lua 调用不得在事务内
- **C3** flow 不可变 → `WmsInventoryFlow` 实体不提供 update 方法
- **C5** 幂等 → IdempotentService 基座
- **F1** 返回 `R<T>`/`TableDataInfo`，异常 `ServiceException`（本 handoff 用 `WmsException extends ServiceException`）
- **F2** 复杂 Redis 用 `RedissonClient`，简单用 `RedisUtils`
- **O1** 埋点：Lua 加载成功/失败、EVALSHA 命中率、CAS 冲突数（本 handoff 先埋日志，监控接 Handoff-3）
- 编码规范：`ServiceImpl`+XML（复杂 SQL）、`log.info("msg", kv(k,v), kv("traceId", MDC.get("traceId")))`、命名走若依（`WmsStockReservation`→`wms_stock_reservation`）

### 3.3 幂等键规约（写死，本 handoff 在 IdempotentService 注释里固化）
```
idempotentKey = orderId + ":" + operationType + ":" + businessNo
operationType ∈ { PREEMPT, CONFIRM, RELEASE }
```

---

## 4. 交付文件清单（预期产出，供 Codex review 比对）

```
ruoyi-modules/ruoyi-wms/
  pom.xml
  src/main/java/org/dromara/wms/
    common/exception/ReservationErrorCode.java
    common/exception/WmsException.java
    common/utils/InventoryKeys.java
    redis/InventoryLuaExecutor.java
    domain/
      WmsStockReservation.java
      WmsOutboundOrder.java
      WmsOutboundOrderItem.java
      WmsInventory.java
      WmsInventoryFlow.java
      WmsIdempotentLog.java
      WmsInventoryCompensate.java
      WmsDiffOrder.java
    mapper/
      WmsStockReservationMapper.java ... (8 个)
    service/IIdempotentService.java
    service/impl/IdempotentServiceImpl.java
  src/main/resources/
    lua/reserve.lua
    lua/release.lua
    mapper/wms/WmsStockReservationMapper.xml
    mapper/wms/WmsOutboundOrderMapper.xml
    mapper/wms/WmsIdempotentLogMapper.xml
    mapper/wms/WmsInventoryFlowMapper.xml  (仅 insert)
    ... 其余 mapper xml
ruoyi-modules/pom.xml                       (注册子模块)
ruoyi-admin/pom.xml                         (引入依赖)
ruoyi-admin/src/main/resources/application.yml (tenant.excludes 补 16 表)
```

---

## 5. 验收标准（DoD，本 handoff）

1. `wms_v2_patch.sql` 执行成功，16 表字段/索引齐全（附执行结果截图/SQL 校验输出）。
2. `tenant.excludes` 含 16 张 wms 表，ruoyi-admin 启动无租户插件报错，启动日志含 wms 模块加载 + Lua EVALSHA sha 打印。
3. `ruoyi-wms` 模块编译通过，`mvn -pl ruoyi-modules/ruoyi-wms -am compile` 成功。
4. `ReservationErrorCode` 14 个码齐全，`WmsException` 抛出被全局处理捕获返回 `R.fail(code,msg)`（写一个 controller 冒烟端点验证）。
5. **Lua 单测**：`reserve.lua` 在内存 Redis 上 EVALSHA —— ①库存充足返回 `code=0`+before/after；②不足返回 `STOCK_INSUFFICIENT`+`insufficient`；③KEYS 与 items 序错配返回 `KEYS_ORDER_MISMATCH`；④All-or-Nothing：两 SKU 一足一不足，全不扣（事后查 available 不变）。
6. 8 个实体 insert/selectById 走通（BaseMapperPlus）。
7. **CAS 单测**：行级 `WmsStockReservationMapper.xml` 与订单级 `WmsOutboundOrderMapper.xml` 的 CAS UPDATE，同 version 二次执行 affected=0。
8. **幂等基座单测**：`tryInsert` 同 key 二次抛/捕获 UNIQUE 冲突，`loadExisting` 读回首次记录，`markSuccess` 落 `process_status=2`+`canonical_items`。
9. 宪法合规：无 `@Transactional` 包 Redis；无 RedisTemplate；flow 实体无 update 方法。

---

## 6. 风险与未覆盖（明示，不留坑）

| 项 | 本 handoff 状态 | 后续 handoff |
|---|---|---|
| R2 接管编排（超时抢占/心跳/扫表） | 只建字段+SQL，不实现编排 | Handoff-3 |
| R1 补偿事件流转 | 只建表+实体，不实现 Job | Handoff-3 |
| R4 脑裂保护模式 | 不实现 | Handoff-3 |
| R6 差异单业务流转 | 只建表+实体 | Handoff-3 |
| S15 MQ 补偿 | 不引 amqp | Handoff-3（或按拍板用 SnailJob+DB 待通知） |
| reserve/confirm/release 业务编排 | 不实现 | Handoff-2 |
| kv 日志工具 | 用 Hutool `Dict`/自建 5 行静态 `kv`，本 handoff 落一个 `LogKv` 工具类 | — |

---

## 7. 自审与交付

- [ ] 实现完成后按 CLAUDE.md 输出：修改了哪些文件 / 核心实现点 / 遵守的约束 / 处理的边界 / 如何验证 / 未覆盖风险。
- [ ] 跑 §5 全部 DoD，附验证输出（不得只声明"通过"）。
- [ ] 提交后由 Codex 做 review（重点：Lua 是否真 All-or-Nothing+R3 校验、CAS XML 是否正确、幂等 UNIQUE 是否生效、是否偷偷引了禁用依赖）。

---

## 8. 待执行者确认的歧义（开工前问 PM，不要脑补）

1. `ruoyi-wms` 模块是否独立建（推荐）还是先放 `ruoyi-system` 下 `wms` 包？——**本 handoff 默认独立建模块**，PM 若不同意需在执行前纠正。
2. Lua 脚本放 `resources/lua/` 还是 `resources/redis/lua/`？——**默认 `resources/lua/`**。
3. `LogKv` 工具放 `ruoyi-wms/common/utils` 还是复用 `ruoyi-common-core`？——**默认放 wms 模块内**，等沉淀稳定再下沉。

> 若以上 3 点 PM 无异议，按默认执行；有异议先停，不自行决断。

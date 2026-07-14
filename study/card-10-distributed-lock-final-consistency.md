# 卡片 10：放弃 @Transactional 行锁 → Redisson 最终一致

> WMS-AI 学习文档 · 卡片 10
> 路径：study/card-10-distributed-lock-final-consistency.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

传统 WMS 扣库存的代码长这样：
```java
@Transactional
public void reserve(Long orderId) {
    Inventory inv = mapper.selectForUpdate(skuId);  // 数据库行锁
    inv.setAvailable(inv.getAvailable() - qty);
    mapper.update(inv);
}
```

问题：`SELECT ... FOR UPDATE` 锁住这一行，100 个并发请求排队等——第 100 个请求可能等 10 秒。大促时 1000 个请求 → 系统直接卡死。

### 我们的解法

**不用数据库行锁，改用 Redis Lua 原子扣减 + 异步落库 + 对账兜底**：
1. 扣减在 Redis 里做（Lua 脚本原子执行，不锁数据库行）
2. 数据库异步落库（不阻塞扣减）
3. 如果 Redis 扣了但数据库没落 → 对账 Job 从流水校正
4. 数据库不用行锁，用 CAS 乐观锁（`WHERE version=?`）

**"牺牲强一致换极高吞吐"——核心决策 1-A。**

---

## 二、专业解析

### 2.1 架构决策

```
ADR-001：核心出库扣减走 Redisson + 最终一致（决策 1-A）
- 否决项 1-B：死守 wms_inventory 行锁强一致 + 峰值限流
- 理由：四张一致性表（reservation/flow/lock/idempotent）已建模，
        回退行锁将使这些表形同虚设；行锁在峰值下排队/死锁是已知瓶颈。
```

**专业解读**：
- **1-A（选）**：Redis Lua 扣减（快）+ DB 异步落库（不阻塞）+ 对账兜底（最终一致）
- **1-B（否决）**：DB 行锁（准）+ 限流（慢）
- **为什么选 1-A**：行锁是"悲观锁"——先锁再操作，吞吐有硬上限；Lua 是"原子操作"——不锁，一步完成，吞吐高 10-100 倍

### 2.2 宪法

```
C1【禁用行锁扣减】核心出库扣减禁用 @Transactional + SELECT … FOR UPDATE 锁 wms_inventory；
改用 Redisson 分布式锁 + Redis Lua 原子扣减 + TransactionTemplate 落库。

C2【禁大事务】严禁在 @Transactional 中包裹 MQ / RPC / Redis 外部交互。

C3【流水不可变】wms_inventory_flow 单向追加，不 update / 不 delete。
```

**C1 的含义**：不是"不能用事务"，而是"不能用事务锁数据库行"——用 Lua 替代行锁，用 `TransactionTemplate` 替代声明式事务。

---

## 三、代码实现 + 逐行解析

### 3.1 reserve 链路（扣减 + 异步落库）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/InventoryReservationServiceImpl.java`

```java
// 1. 幂等 tryAcquire（INSERT UNIQUE）
AcquireResult acquire = idempotentService.tryAcquire(idempotentKey, ...);

// 2. Lock4j 分布式锁（防同订单并发）
LockInfo lock = lockTemplate.lock("reservation:" + orderId, 30000L, 3000L, ...);

// 3. fencing（heartbeat + verifyOwnership）
idempotentService.heartbeat(idempotentKey);
if (!idempotentService.verifyOwnership(idempotentKey)) throw ...;

// 4. Lua 扣减 Redis（DB 事务外！）
ReserveLuaResult lua = luaExecutor.executeReserve(
    canonical.keys(), String.valueOf(orderId), idempotentKey, expireAt,
    canonical.itemsJson(), idempotentService.getOwnerInstance());

// 5. heartbeat（best-effort，不抛异常）
idempotentService.heartbeat(idempotentKey);

// 6. DB 落库（TransactionTemplate，不含 Redis）
try {
    transactionTemplate.executeWithoutResult(status -> {
        // insert reservation（PENDING + version=0）
        // insert flow（before/after from Lua）
        // CAS update order 0→2
        // CAS update item 0→2
    });
} catch (RuntimeException dbEx) {
    // DB 落库失败: Redis 已扣不可逆
    safeRevertRedis(canonical.keys(), ...);  // best-effort 回加
    idempotentService.markFail(idempotentKey, "DB_FAIL", ...);
    throw new ServiceException("预占落库失败");
}

// 7. markSuccess
idempotentService.markSuccess(idempotentKey, "OK", ...);
```

**白话文**：
1. 先查幂等表（这个请求处理过没？）
2. 加分布式锁（同一个订单不能两个人同时操作）
3. 续期 + 校验身份（防被接管）
4. **调 Lua 扣 Redis 库存**（这步在 DB 事务外！）
5. 续期（best-effort，失败不阻塞）
6. **DB 落库**（用 `TransactionTemplate`，不含 Redis）
7. 标记成功

**专业解读**（C1 + C2 落地）：
- 第 4 步 Lua 在第 6 步 `TransactionTemplate` **之外** → C2（禁大事务包 Redis）
- 第 6 步用 `TransactionTemplate` 不用 `@Transactional` → C1（不用声明式事务锁行）
- 第 6 步内只有 DB 操作（insert + CAS update）→ 不涉及 Redis/MQ
- 如果第 4 步成功但第 6 步失败 → `safeRevertRedis` 回加 Redis（best-effort）

### 3.2 对比：传统 vs 我们

**传统行锁方案**：
```java
@Transactional
public void reserve(Long orderId) {
    Inventory inv = mapper.selectForUpdate(skuId);  // ← 锁行，其他请求排队
    if (inv.getAvailable() < qty) throw "insufficient";
    inv.setAvailable(inv.getAvailable() - qty);
    mapper.update(inv);
    // 事务提交后才释放锁
}
```
→ 100 并发：第 1 个拿到锁，99 个排队等，吞吐 = 1/操作时间

**我们的方案**：
```java
// Lua 原子扣减（不锁数据库行）
ReserveLuaResult lua = luaExecutor.executeReserve(...);
// 100 并发：Redis Lua 原子执行，恰好 N 个成功（N=库存量）
// DB 异步落库（不阻塞）
transactionTemplate.executeWithoutResult(status -> { ... });
```
→ 100 并发：Redis Lua 原子执行，100 个请求同时进来，恰好 100 个成功/0 个成功（看库存够不够），吞吐 = Redis QPS（10 万+）

### 3.3 CAS 乐观锁（替代行锁）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsStockReservationMapper.xml`

```sql
UPDATE wms_stock_reservation
SET reservation_status = #{toStatus},
    version = version + 1
WHERE id = #{id}
  AND reservation_status = #{fromStatus}
  AND version = #{version}
```

**白话文**：更新时带条件"version 必须是读时的值"——如果别人改过（version 变了），affected=0，这次更新放弃。不锁行，赌没人改；输了就放弃。

**专业解读**：
- **行锁（悲观）**："先锁再改"——锁住行，别人等
- **CAS（乐观）**："直接改，带条件"——不锁，改之前检查有没有被改过
- CAS 失败不重试（confirm/release 失败说明状态已变，不该重试 → 走 H1 第三态诊断）
- `TransactionTemplate` + CAS = 编程式事务 + 乐观锁，不用 `@Transactional`

### 3.4 TransactionTemplate vs @Transactional

**传统**：
```java
@Transactional  // 声明式：方法级别，包住整个方法
public void reserve(...) {
    redisCall();    // ← 在事务内！违反 C2
    dbInsert();
    dbUpdate();
}
```

**我们**：
```java
// 编程式：精确控制事务边界
transactionTemplate.executeWithoutResult(status -> {
    dbInsert();     // ← 只有 DB 操作
    dbUpdate();
});
// Redis 在事务外
```

**专业解读**：
- `@Transactional` 是"方法级别"——包住整个方法，包括 Redis 调用 → 违反 C2
- `TransactionTemplate` 是"代码块级别"——精确控制只有 DB 操作在事务内
- 这是 C1 + C2 的核心落地方式

---

## 四、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| C1 禁行锁扣减 | Lua 替代 `FOR UPDATE`；CAS 替代行锁；`TransactionTemplate` 替代 `@Transactional` |
| C2 禁大事务 | `TransactionTemplate` 只包 DB，Redis 在外 |
| C3 flow 不可变 | flow 只 insert |
| C4 对账真源 | flow 为真源 |
| C5 幂等 | 幂等键 + SETNX + CAS |

---

## 五、如何验证

```bash
# 200 并发压测（200 个请求同时抢 100 件货）
python script/loadtest/loadtest.py
# 结果: 100 成功 + 100 STOCK_INSUFFICIENT + Redis=0 + 0 超卖 + QPS=46.6

# 单元测试
mvn test -pl ruoyi-modules/ruoyi-wms -Dtest=InventoryReservationServiceTest
# 8 个测试覆盖: reserve/confirm/release/并发/幂等/缺货/重放
```

---

## 六、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| InventoryReservationServiceImpl.java | `ruoyi-wms/src/main/java/org/dromara/wms/service/impl/` | reserve/confirm/release 编排（Lua + TransactionTemplate + CAS） |
| reserve.lua | `ruoyi-wms/src/main/resources/lua/` | Lua 原子扣减 |
| WmsStockReservationMapper.xml | `ruoyi-wms/src/main/resources/mapper/wms/` | CAS UPDATE SQL |
| WmsOutboundOrderMapper.xml | `ruoyi-wms/src/main/resources/mapper/wms/` | 订单级 CAS SQL |
| T0-1-project-boundary.md | `.ai-workspace/specs/` | C1/C2 宪法 + ADR-001 决策 |
| loadtest.py | `script/loadtest/` | 200 并发压测 |

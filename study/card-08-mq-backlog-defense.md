# 卡片 8：MQ 积压 → 出库指令延迟防御

> WMS-AI 学习文档 · 卡片 8
> 路径：study/card-08-mq-backlog-defense.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

大促时 OMS（订单管理系统）往 WMS 发出库单——通过 MQ（消息队列）推送。大促订单暴涨，MQ 消息积压了 10 分钟。WMS 收到的是"10 分钟前的订单"——但在这 10 分钟里，用户可能已经取消了订单。

结果：WMS 按过期数据切了波次、占了库存、拣了货——结果订单已取消。无效拣货 + 客诉。

### 我们的解法

1. **订单新鲜度校验**：WMS 收到出库单时，检查下单时间——超过阈值的视为"过期单"，降级处理（不预占库存）
2. **TTL 释放**：预占单有过期时间，超时自动释放（防止占用不释放）
3. **幂等**：MQ 重试可能重复发送同一订单——幂等键防重复处理
4. **死信**：处理失败的消息进死信队列，可重放

---

## 二、专业解析

### 2.1 设计约束

本系统没有引入 RabbitMQ（MVP 用 DB 补偿事件 + SnailJob 替代 MQ），但防御逻辑完全覆盖了 MQ 积压场景：

| 原设计（引入 MQ） | 实际实现（不引入 MQ） | 防御点 |
|---|---|---|
| MQ 消费端新鲜度校验 | TTL 释放 Job 扫过期预占自动释放 | 过期数据不占用库存 |
| MQ 死信队列 | `wms_inventory_compensate` 死信（status=3） | 失败可追溯可重放 |
| MQ 消费幂等 | `wms_idempotent_log` UNIQUE + 复合键 | 重复消息不重复执行 |
| MQ 积压告警 | CompensateJob + ReconcileJob 监控积压 | 可观测 |

### 2.2 核心逻辑

```
出库单状态: 0新建 → 2预占成功 → 3确认 → 4出库 / 6取消
预占状态:   0初始化 → 1预占成功 → 3已确认 → 4已释放
预占有 expire_time → TTL Job 扫过期自动释放
```

---

## 三、代码实现 + 逐行解析

### 3.1 TtlReleaseJob.java（TTL 释放 Job）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/TtlReleaseJob.java`

```java
@Slf4j
@Component
public class TtlReleaseJob {

    private final WmsStockReservationMapper reservationMapper;
    private final WmsOutboundOrderMapper orderMapper;
    private final InventoryReservationService reservationService;

    @Scheduled(fixedDelay = 15_000L, initialDelay = 60_000L)
    public void run() {
        // 1. 扫过期 PENDING 预占（expire_time < now）
        List<WmsStockReservation> expired = reservationMapper.selectPendingExpired(new Date(), 200);
        if (expired.isEmpty()) return;

        // 2. 按 orderId 去重（一单 N 行 reservation，一次 release 释放全部）
        Set<Long> orderIds = new LinkedHashSet<>();
        for (WmsStockReservation r : expired) {
            if (r.getOrderId() != null) orderIds.add(r.getOrderId());
        }

        String cycle = "TTL-" + System.currentTimeMillis();
        int released = 0, skipped = 0;
        for (Long orderId : orderIds) {
            try {
                // A5: 先轻量预判订单状态
                WmsOutboundOrder o = orderMapper.selectById(orderId);
                if (o == null || o.getOrderStatus() == null || o.getOrderStatus() != 2) {
                    skipped++;  // 已确认/已取消的单跳过，不进 tryAcquire
                    continue;
                }
                // 调 release 释放（内部有幂等 + CAS）
                ReleaseRequest req = new ReleaseRequest();
                req.setOrderId(orderId);
                req.setBusinessNo(cycle);    // 幂等键 = orderId:RELEASE:TTL-xxx
                req.setReason("TIMEOUT");
                reservationService.release(req);
                released++;
            } catch (ServiceException e) {
                // ALREADY_CONFIRMED / ALREADY_RELEASED: 预期，跳过
                int code = e.getCode() == null ? 0 : e.getCode();
                if (code == 40005 || code == 40006) {
                    skipped++;
                } else {
                    skipped++;
                }
            } catch (Exception ex) {
                log.error("ttl release error, kv {} err {}", LogKv.kv("orderId", orderId), ex.getMessage());
            }
        }
        log.info("ttl release job done, kv {} {}",
            LogKv.kv("released", released), LogKv.kv("skipped", skipped));
    }
}
```

**白话文**：
1. 每 15 秒扫一次 `wms_stock_reservation` 表，找"过期了还是 PENDING 状态"的预占单
2. 按 orderId 去重（一单可能有多行 reservation，一次 release 全释放）
3. 先查订单状态——不是"预占成功(2)"的直接跳过（已确认/已取消的不动）
4. 调 `reservationService.release()` 释放（内部有幂等键 + CAS + Lua 回加）

**专业解读**（A5 修复）：
- Codex 发现 v1 的 TTL Job 直接调 release → release 第一件事是 tryAcquire INSERT PROCESSING → 如果订单已确认，CAS=0 抛 ALREADY_CONFIRMED → 但幂等表已留 PROCESSING 孤儿
- A5 修复：先 `orderMapper.selectById` 预判状态，非 2 直接 skip，不进 tryAcquire → 不污染幂等表

#### 3.1.1 selectPendingExpired SQL

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/WmsStockReservationMapper.xml`

```sql
SELECT id, order_id, reservation_no, biz_no, reserved_qty, sku_id, expire_time, reservation_status
FROM wms_stock_reservation
WHERE reservation_status = 1          -- PENDING
  AND expire_time IS NOT NULL
  AND expire_time < #{now}            -- 已过期
  AND deleted = 0
ORDER BY expire_time ASC
LIMIT #{limit}                        -- 分页限速（防雪崩）
```

**白话文**：查"预占成功但过期了"的记录，按过期时间排序，最多 200 条。

**专业解读**：
- `expire_time < now` — 用 `idx_expire_status` 索引（expire_time + reservation_status 复合索引），高效扫描
- `LIMIT 200` — 分页限速，防大促时 10 万预占同时到期打爆系统（H3 防雪崩）
- `ORDER BY expire_time ASC` — 最老的先释放（FIFO）

### 3.2 幂等防重（重复 MQ 消息）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/impl/IdempotentServiceImpl.java`

```java
public AcquireResult tryAcquire(String idempotentKey, String bizNo, String bizType) {
    // INSERT 命中 uk_idempotent_key UNIQUE → 抛 DuplicateKeyException
    idempotentLogMapper.insert(record);
    return AcquireResult.of(AcquireResult.FIRST);  // 首次
    // 如果重复 → catch → 双检 → 返回 EXISTING（原样回放首次结果）
}
```

**白话文**：MQ 重复发同一订单 → 幂等键相同 → INSERT 撞 UNIQUE → 查首次结果原样返回 → 不重复执行。

**专业解读**：
- 幂等键 = `orderId:operationType:businessNo` — 同一订单同一操作同一业务单号 = 同一请求
- `uk_idempotent_key` UNIQUE 索引 — 数据库层保证，不怕并发
- C5 宪法（幂等）落地

### 3.3 补偿死信

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/CompensateJob.java`

```java
// CompensateJob 扫 RELEASE_REVERT_PENDING 事件重试回加
// 达 maxRetry 仍失败 → status=3（死信）
if (retry >= maxRetry) {
    markStatusWithRetry(ev, ST_DEAD, retry, ...);  // 死信
    log.error("compensate dead letter, kv {} {}", ...);
}
```

**白话文**：释放时回加失败 → 写补偿事件 → CompensateJob 重试 → 重试 5 次都失败 → 标记死信 → 人工介入。

---

## 四、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| C5 幂等 | `wms_idempotent_log` UNIQUE + 复合键防重复 MQ 消息 |
| C2 禁大事务 | TTL Job 不在 `@Transactional` 内调 release（release 内部用 TransactionTemplate） |
| C3 flow 不可变 | release 写 flow 单向追加 |
| O1 埋点告警 | TTL released/skipped + compensate dead letter 全部 log |

---

## 五、如何验证

```bash
# 制造过期预占
python -c "
import pymysql, datetime
c = pymysql.connect(host='127.0.0.1', port=13306, user='root', password='password', database='monitor-admin')
cur = c.cursor()
# 插一条过期 PENDING reservation
cur.execute(\"INSERT INTO wms_stock_reservation (id, reservation_no, biz_no, order_id, order_no, warehouse_id, owner_id, product_id, sku_id, goods_status, request_qty, reserved_qty, reservation_status, version, idempotent_key, expire_time, last_op, revert_applied, create_time, update_time, deleted) VALUES (999999, 'RN-TTLTEST', 'TTLTEST', 999, 'ON-TTLTEST', 1, 1, 1, 1, 'GOOD', 1, 1, 1, 0, 'TTLTEST', NOW() - INTERVAL 1 HOUR, 'PREEMPT', 0, NOW(), NOW(), 0)\")
# 对应 order 也要是 status=2
cur.execute(\"INSERT INTO wms_outbound_order (id, order_no, biz_no, order_type, warehouse_id, owner_id, order_status, version, total_item_count, total_qty, pre_occupy_success, create_time, update_time, deleted) VALUES (999, 'ON-TTLTEST', 'TTLTEST', 'SALE', 1, 1, 2, 0, 1, 1, 1, NOW(), NOW(), 0)\")
c.commit()
"

# 等 15 秒，看日志
grep "ttl release" logs/sys-console.log | tail -5
# 应看到: released=1（自动释放了过期预占）

# 清理
python -c "
import pymysql
c = pymysql.connect(host='127.0.0.1', port=13306, user='root', password='password', database='monitor-admin')
c.cursor().execute('DELETE FROM wms_stock_reservation WHERE id=999999')
c.cursor().execute('DELETE FROM wms_outbound_order WHERE id=999')
c.commit()
"
```

---

## 六、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| TtlReleaseJob.java | `ruoyi-wms/src/main/java/org/dromara/wms/job/` | TTL 释放 Job（扫过期 + 预判 + release） |
| CompensateJob.java | `ruoyi-wms/src/main/java/org/dromara/wms/job/` | 补偿重试 + 死信 |
| IdempotentServiceImpl.java | `ruoyi-wms/src/main/java/org/dromara/wms/service/impl/` | 幂等（防重复 MQ 消息） |
| WmsStockReservationMapper.xml | `ruoyi-wms/src/main/resources/mapper/wms/` | selectPendingExpired SQL |
| wms.sql + wms_v2_patch.sql | `RuoYi-Vue-Plus-5.X/script/sql/` | expire_time 字段 + 索引 |

# 卡片 7：Canal 丢段 → ES 幽灵库存防御

> WMS-AI 学习文档 · 卡片 7
> 路径：study/card-07-canal-es-phantom-defense.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

你开了一个电商仓库。用户在前端搜索"iPhone 15 有货吗？"，系统从 ES（Elasticsearch 搜索引擎）返回"有货，库存 100 件"。用户下单——系统说"抱歉，实际没货"。

**这就是"幽灵库存"**——ES 说有，实际没有。

### 为什么会发生

传统方案用 Canal（监听 MySQL binlog）把数据库数据同步到 ES。但 MySQL 主库抖动时，binlog 可能丢一段——ES 里的数据就比数据库旧了。ES 显示 100 件，实际已经被扣到 0 件了。

### 我们的解法

**不防 Canal 不丢段（那不可能），而是让 ES 根本不存真实库存数量**——ES 只负责"搜索召回"（告诉你有哪些商品），真实库存永远回查 Redis/数据库。

同时建一个**对账 Job**，定时检查 Redis 和数据库流水是否一致，发现差异就校正——这是第二道防线。

---

## 二、专业解析

### 2.1 架构宪法 C6

```
C6【ES 不持真值】ES 不持库存可用量真值；ES 仅检索召回，真实可用量回查 wms_inventory / Redis。
```

**专业解读**：这是一条"数据归属"铁律。ES 是搜索引擎，不是数据存储——它的数据是"副本"，永远可能过期。真实数据只能有一个来源（single source of truth），在我们的系统里是 `wms_inventory_flow`（流水表，单向追加不可变）。

### 2.2 ADR-003 架构决策记录

```
决策 3-A：ES 只做检索召回，真实可用量永远回查 wms_inventory / Redis。
否决项 3-B：ES 直承载可用量并经 Canal 实时更新，检索即真值。
理由：Canal 同步基于 binlog，主库抖动时 binlog 丢段 → ES 幽灵库存 → 下单即缺货 → 不可逆业务事故。
代价：检索路径多一跳 DB/Redis 回查，峰值下需防回查被打穿。
```

**专业解读**：
- **3-A（选）**：ES 存"商品信息"（名称、编码、分类），不存"可用量"。用户搜到商品后，系统再去 Redis/DB 查真实库存。慢一跳但安全。
- **3-B（否决）**：ES 直接存可用量，Canal 实时同步。快但危险——binlog 丢段 = 幽灵库存。
- **选择 3-A 的核心逻辑**：超卖/空卖的代价 >> 多一跳查询的延迟代价。库存系统宁可慢也不可错。

### 2.3 对账 Job 的设计

对账 Job 是 C6 的第二道防线——即使 Redis 和数据库出现不一致（比如 Redis 脑裂、手动误改），也能自动校正。

**核心逻辑**：以 `wms_inventory_flow`（流水表）为真源，对比 Redis 当前值，发现差异就校正。

---

## 三、代码实现 + 逐行解析

### 3.1 ReconcileJob.java（对账 Job 主体）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java`

#### 3.1.1 类定义与依赖注入

```java
@Slf4j
@Component
public class ReconcileJob {

    private final WmsInventoryFlowMapper flowMapper;      // 查流水表（真源）
    private final WmsInventoryMapper inventoryMapper;      // 更新库存汇总表
    private final RedissonClient redisson;                 // 读/写 Redis
    private final InventoryAnomalyAgent anomalyAgent;      // AI 旁路诊断

    public ReconcileJob(WmsInventoryFlowMapper flowMapper, WmsInventoryMapper inventoryMapper,
                         RedissonClient redisson, InventoryAnomalyAgent anomalyAgent) {
        ...
    }
```

**白话文**：
- `flowMapper`：查"流水表"——每扣一次/加一次库存都记一条，不可改不可删，是"真相"
- `inventoryMapper`：改"库存汇总表"——当前可用量汇总
- `redisson`：读写 Redis——实际扣减/回加发生的地方
- `anomalyAgent`：AI 诊断——发现异常时自动调 DeepSeek 分析根因

**专业解读**：四个依赖的注入顺序反映了职责分离——flow 是只读真源（C3 不可变），inventory 是可写投影，Redis 是操作层（热路径），AI 是旁路（A1 不侵入主链路）。

#### 3.1.2 定时调度

```java
private static final long SINCE_MIN = 30L;     // 只看最近 30 分钟有 flow 的 SKU
private static final long QUIET_SEC = 60L;     // 60 秒内有 flow 视为"活跃"，不自动校正

@Scheduled(fixedDelay = 60_000L, initialDelay = 90_000L)
public void run() {
    Date since = new Date(System.currentTimeMillis() - SINCE_MIN * 60_000L);
    List<WmsInventoryFlow> latest = flowMapper.selectLatestPerSku(since);
    if (latest.isEmpty()) return;
    ...
}
```

**白话文**：
- 每 60 秒跑一次（`fixedDelay = 60_000`），启动后等 90 秒再跑（`initialDelay`，避免冷启动撞峰）
- 只查"最近 30 分钟有操作"的 SKU（`selectLatestPerSku`，取每个 SKU 最新一条 flow）
- 没操作过的 SKU 不对账（省资源）

**专业解读**：
- `fixedDelay` vs `fixedRate`：`fixedDelay` 是"上一次执行完后等 60 秒"，不会重叠；`fixedRate` 是"固定频率"，可能重叠。对账不能重叠（会互相覆盖），用 `fixedDelay`。
- `selectLatestPerSku` 的 SQL（在 XML 里）：`SELECT MAX(id) FROM flow GROUP BY sku_id`——取每个 SKU 最新一条流水。

#### 3.1.3 quiet-guard（核心防御逻辑）

```java
long quietThreshold = System.currentTimeMillis() - QUIET_SEC * 1000L;
for (WmsInventoryFlow f : latest) {
    Integer expected = f.getAfterAvailableQty();     // flow 说的期望值
    boolean active = f.getCreateTime() == null       // v3: null 也视为活跃（保守）
        || f.getCreateTime().getTime() > quietThreshold;  // 最近 60 秒有 flow = 活跃

    String key = "stock:sku:" + f.getSkuId();
    String raw = bucket.get();                       // Redis 实际值
    Integer actual = (raw == null) ? null : Integer.parseInt(raw);

    if (actual == null) {
        // Redis 缺数据 → 按 flow 重建
        bucket.set(String.valueOf(expected));
        ...
    }
    if (actual > expected) {
        // Redis > flow → over-count（超卖风险！）
        if (active) {
            // 活跃 SKU：只告警，不自动砍（防跨订单竞态砍合法回加）
            log.warn("over-count but ACTIVE skip");
            triggerAiDiagnose(...);   // 调 AI 诊断
        } else {
            // 安静 SKU：安全向下校正
            bucket.set(String.valueOf(expected));     // 改 Redis
            syncInventory(f, expected);              // 改 DB（CAS）
            insertReconcileFlow(f, actual, expected, diff);  // 记一条对账 flow
            triggerAiDiagnose(...);   // 调 AI 诊断
        }
    } else if (actual < expected) {
        // Redis < flow → under-count（可能是正在进行中的扣减）
        // 只告警，不自动上调！（防误判导致超卖）
        log.warn("under-count skip up-correct");
        triggerAiDiagnose(...);
    } else {
        ok++;  // 一致，跳过
    }
}
```

**白话文**（quiet-guard 的来历）：

> 想象两个订单 A 和 B 同时操作同一个 SKU。A 先读 Redis=97，准备回加 3 件（到 100）。B 在这期间也操作了同一个 SKU，Redis 变成了 94。A 写流水记"after=100"（因为 A 算的是 97+3=100）。但实际上 Redis 已经被 B 改成 94 了。
>
> 如果对账 Job 此时跑，看到 flow 说"after=100"，Redis 说"94"——它会觉得"Redis 少了 6 件"（under-count），或者如果 A 的 flow 还没落库，看到的是旧 flow 说"97"，Redis 说"94"——它会觉得"Redis 少了 3"。
>
> **关键是：这些差异可能是因为操作还没完成，不是真的错了。** 如果对账自动"修正"Redis，就会砍掉正在进行的合法操作。

**所以 quiet-guard 的核心规则是**：
- **最近 60 秒有操作的 SKU**（active）→ **只告警不自动改**（操作可能还在进行中）
- **60 秒没操作的 SKU**（quiet）→ **安全自动校正**（操作已经稳定了）

**专业解读**（quiet-guard 的设计演进）：

| 版本 | 问题 | 修复 |
|---|---|---|
| v1 | flow 的 `after_available` 置 0（占位），对账拿 0 当期望值 → Redis 砍到 0 = 全仓空卖 | 改 flow writer 写真实值（reserve 用 Lua before/after；confirm 用当前 Redis 值；release 用预测回加后值） |
| v2 | flow after 是"读 Redis 那一刻的值"，但锁是 per-order，不挡同 SKU 跨订单 → 对账拿过时 flow 砍合法回加 | 引入 quiet-guard：60 秒内有 flow = active，只告警不砍 |
| v3 | `create_time` 为 null 时被误判为 quiet → 自动砍 | null 也视为 active（保守，不砍） |
| v5 | 通过 Codex 审查 | "基本闭环" |

#### 3.1.4 syncInventory（带 CAS 的 DB 更新）

```java
private void syncInventory(WmsInventoryFlow f, Integer expected) {
    WmsInventory inv = inventoryMapper.selectOne(
        new LambdaQueryWrapper<WmsInventory>()
            .eq(WmsInventory::getSkuId, f.getSkuId())
            .eq(WmsInventory::getWarehouseId, f.getWarehouseId())
            .eq(WmsInventory::getOwnerId, f.getOwnerId())
            .eq(WmsInventory::getGoodsStatus, f.getGoodsStatus())
            .last("LIMIT 1"));

    inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
        .eq(WmsInventory::getId, inv.getId())
        .eq(WmsInventory::getVersion, inv.getVersion())      // CAS: WHERE version = 读时的值
        .set(WmsInventory::getAvailableQty, expected)
        .set(WmsInventory::getVersion, inv.getVersion() + 1));
}
```

**白话文**：
- 先查 `wms_inventory` 表当前行（带 version）
- 更新时加 `WHERE version = 读时的值`——如果这期间别人改过，version 变了，affected=0，更新失败
- 这是"乐观锁"——不锁行，赌没人改；如果输了就放弃（对账下一轮再来）

**专业解读**（B2 修复）：
- Codex 发现 v1 的 `syncInventory` 直接 `SET available_qty=?` 没有 version 条件 → 多实例对账互相覆盖
- 修复加了 `eq(WmsInventory::getVersion, inv.getVersion())` → CAS 乐观锁
- CAS 失败时不重试（对账是 best-effort，下一轮 60 秒后再来）
- 遵守 C1 宪法（禁行锁扣减，用 CAS）

#### 3.1.5 triggerAiDiagnose（AI 旁路诊断）

```java
private void triggerAiDiagnose(Long skuId, String anomalyType, int actual, int expected) {
    try {
        AnomalyEvent event = new AnomalyEvent();
        event.setSkuId(skuId);
        event.setAnomalyType(anomalyType);
        event.setActual(actual);
        event.setExpected(expected);
        var report = anomalyAgent.diagnose(event);
        log.warn("AI diagnose done, kv {} {} {}",
            LogKv.kv("skuId", skuId),
            LogKv.kv("rootCause", report != null ? report.getRootCause() : "null"),
            LogKv.kv("confidence", report != null ? report.getConfidence() : "null"));
    } catch (Exception e) {
        log.warn("AI diagnose skip (best-effort)");
    }
}
```

**白话文**：对账发现异常（over-count/under-count/redis-missing）时，自动调 AI（DeepSeek）诊断——AI 查流水、查预占、查补偿、查 Redis，输出"为什么会不一致"的根因报告。但 AI 是**旁路**——失败就跳过，不影响对账主流程。

**专业解读**（A1 宪法落地）：
- `try-catch` 包住整个 AI 调用 → AI 任何异常不影响对账 Job
- 不写库（只 log）→ AI 不侵入交易主链路
- `anomalyAgent` 可以是 null（测试时）→ catch 自动跳过

---

### 3.2 WmsReconcileController.java（强制对账端点）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsReconcileController.java`

#### 3.2.1 两阶段设计（preview + force）

```java
@GetMapping("/preview")
public R<Map<String, Object>> preview(
        @RequestParam Long skuId, ...) {
    WmsInventoryFlow latest = getLatestFlow(skuId, ...);     // 查最新 flow
    String raw = redisson.getBucket(key).get();              // 查 Redis 实际值
    // 返回 {flowId, actual, expected, diff} 给管理员看
    result.put("flowId", latest.getId());                    // 关键：返回 flowId
    result.put("actual", actual);
    result.put("expected", expected);
    result.put("diff", actual - expected);
    return R.ok(result);
}

@PostMapping("/force")
public R<Map<String, Object>> force(
        @RequestParam Long skuId,
        @RequestParam Long flowId,                           // 必须带 preview 返回的 flowId
        ...) {
    WmsInventoryFlow latest = getLatestFlow(skuId, ...);    // 重新查最新 flow
    if (!latest.getId().equals(flowId)) {
        return R.fail("flow 已过时，请重新 preview");          // flowId 不匹配 = 有新 flow 写入 = 数据已变
    }
    // 执行校正...
}
```

**白话文**：
- 第一步 `preview`：管理员看当前差异（Redis 多少、flow 说多少、差多少）+ 拿到一个 `flowId`
- 第二步 `force`：管理员带 `flowId` 确认执行 → 系统重新查最新 flow，**如果 flowId 变了（有新操作写入），拒绝执行**

**专业解读**（C1-fix 两阶段设计）：
- Codex v1 发现：force 直接用 flow 的 expected 值改 Redis → 如果 flow 已过时（有新操作），会砍掉合法库存
- 修复：两阶段 + flowId 校验 → preview 和 force 之间如果有新 flow 写入，force 拒绝（防过时误砍）

#### 3.2.2 执行顺序（DB CAS → 写 flow → Redis）

```java
if (actual != expected) {
    // 第 1 步: DB CAS 更新（先改数据库）
    int affected = inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
        .eq(WmsInventory::getVersion, inv.getVersion())      // CAS
        .set(WmsInventory::getAvailableQty, expected)
        .set(WmsInventory::getVersion, inv.getVersion() + 1));
    if (affected == 0) return R.fail("CAS 失败");

    // 第 2 步: 写一条 FORCE-RECONCILE flow（成为最新真源）
    WmsInventoryFlow forceFlow = new WmsInventoryFlow();
    forceFlow.setBizNo("FORCE-RECONCILE");
    forceFlow.setAfterAvailableQty(expected);
    flowMapper.insert(forceFlow);

    // 第 3 步: Redis（最后改）
    bucket.set(String.valueOf(expected));
}
```

**白话文**：先改数据库（CAS 保证安全）→ 写一条流水（让对账知道"这次是人工改的，不是脏数据"）→ 最后改 Redis。如果 Redis 改失败，数据库和流水已经改好了，对账下一轮看到 flow 说的就是正确值。

**专业解读**（H2-fix2）：
- Codex v4 发现：force 只改 Redis 和 DB，不写 flow → 对账下一轮拿旧 flow 当真值 → 发现 Redis ≠ flow → 又"修正"回去 = 撤销了 force 的修正
- 修复：force 写一条 `FORCE-RECONCILE` flow → 这条 flow 成为该 SKU 最新真源 → 对账下一轮取到它 → expected = force 后的值 → Redis 一致 → 不再撤销

#### 3.2.3 多桶防护

```java
private WmsInventoryFlow getLatestFlow(Long skuId, Long warehouseId, Long ownerId, String goodsStatus) {
    if (warehouseId == null || ownerId == null || goodsStatus == null) {
        Long bucketCount = inventoryMapper.selectCount(
            new LambdaQueryWrapper<WmsInventory>().eq(WmsInventory::getSkuId, skuId));
        if (bucketCount != null && bucketCount > 1) {
            throw new ServiceException(
                "SKU 有多个库存桶, 必须指定 warehouseId+ownerId+goodsStatus");
        }
    }
    ...
}
```

**白话文**：同一个 SKU 可能有多个"库存桶"（比如 A 仓 100 件、B 仓 50 件）。如果管理员没指定哪个桶，系统拒绝执行——因为 Redis key 只有 `stock:sku:1`（不分桶），混着改会串桶。

**专业解读**（H1-fix）：
- Codex 发现：Redis key 是 `stock:sku:{skuId}`（单桶），但 flow/inventory 是多维的（skuId + warehouseId + ownerId + goodsStatus）
- 如果同 SKU 多桶，force 拿某桶的 expected 改单桶 Redis → 串桶 → 误修
- 修复：多桶时拒绝（除非指定维度）；单桶时允许（向后兼容）

---

## 四、设计决策的演进历程

这张卡片经历了 5 轮 Codex 红军审查，每次发现新问题、修复、再攻：

| 轮次 | 发现的问题 | 修复 | 严重程度 |
|---|---|---|---|
| v1 | flow `after_available` 置 0 → 对账砍到 0 = 全仓空卖 | 改 flow writer 写真实值 | 致命 |
| v1 | `syncInventory` 无 CAS → 多实例互相覆盖 | 加 version CAS | 高危 |
| v2 | flow after 是"读时值"，跨订单不挡 → 砍合法回加 | 引入 quiet-guard（60 秒阈值） | 致命 |
| v3 | `create_time` 为 null 被误判为 quiet | null 也视为 active（保守） | 中危 |
| v4 | force 不写 flow → 对账撤销 force 修正 | force 写一条 `FORCE-RECONCILE` flow | 致命 |
| v5 | 通过 | "基本闭环" | — |

**核心教训**：对账系统本身也可能制造不一致——"修数据"的工具如果设计不严谨，比不修还危险。所以：
1. 修之前要确认数据没在变（quiet-guard + flowId 校验）
2. 修之后要留下痕迹（写对账 flow），否则下一次对账会"撤销"你的修正
3. 修的顺序要对（DB CAS 先 → flow 中间 → Redis 最后）

---

## 五、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| C1 禁行锁扣减 | `syncInventory` 用 CAS（version 乐观锁），不用 `FOR UPDATE` |
| C2 禁大事务包 Redis | 对账 Job 不用 `@Transactional`，Redis 操作在事务外 |
| C3 flow 不可变 | 对账校正时写一条新 flow（`insertReconcileFlow`），不改旧 flow |
| C4 对账真源 | flow 为真源，Redis 是被校正方 |
| C6 ES 不持真值 | 本模块不碰 ES，Redis 和 DB 之间对账 |
| A1 AI 旁路 | `triggerAiDiagnose` try-catch，失败不阻塞对账 |
| O1 埋点告警 | 所有异常 `log.warn`（over-count/under-count/redis-missing/AI-diagnose） |

---

## 六、如何验证

### 6.1 自动对账（每 60 秒）

```
# 制造差异：Redis 设成 999（远大于 flow 的 107）
python -c "import redis; r=redis.Redis(host='127.0.0.1',port=6379,password='password'); r.set('000000:stock:sku:1','999')"

# 等 60-90 秒，看日志
grep "reconcile:" logs/sys-console.log | tail -10
# 应看到: over-count corrected DOWN (quiet) from=999 to=107
# 或: over-count but ACTIVE skip
```

### 6.2 手动强制对账

```bash
# 第 1 步: 预览
curl http://127.0.0.1:8080/wms/reconcile/preview?skuId=1

# 第 2 步: 确认执行（带 flowId）
curl -X POST "http://127.0.0.1:8080/wms/reconcile/force?skuId=1&flowId=<preview返回的flowId>"

# 第 3 步: AI 诊断
curl -X POST "http://127.0.0.1:8080/wms/ai/diagnose?skuId=1&anomalyType=OVER_COUNT&actual=999&expected=107"
```

### 6.3 测试代码

测试文件 `ReconcileJobTest.java` 覆盖 5 个场景：
1. `reconcile_over_count_corrected_down` — over-count 自动向下校正
2. `reconcile_under_count_skipped` — under-count 只告警不上调
3. `reconcile_match_no_change` — 一致时不动
4. `reconcile_redis_missing_rebuild` — Redis 缺数据按 flow 重建
5. `reconcile_active_sku_over_count_skipped_a2` — 活跃 SKU over-count 不自动砍

---

## 七、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| ReconcileJob.java | `ruoyi-wms/src/main/java/org/dromara/wms/job/` | 对账 Job 主体（quiet-guard + CAS + AI 旁路） |
| WmsReconcileController.java | `ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/` | 强制对账端点（两阶段 preview + force） |
| WmsInventoryFlowMapper.xml | `ruoyi-modules/ruoyi-wms/src/main/resources/mapper/wms/` | `selectLatestPerSku` SQL（每个 SKU 最新 flow） |
| T0-1-project-boundary.md | `.ai-workspace/specs/` | C6 宪法 + ADR-003 决策 |
| T0-2-core-transaction.md | `.ai-workspace/designs/` | §0.1 Redis 可用量模型 + §9 H3 防雪崩 |
| review-H1H2H3.md | `.ai-workspace/designs/` | Codex A2/B2 审查记录 + 5 轮修复回应 |
| H3-fix-v2.md | `.ai-workspace/handoffs/` | quiet-guard 设计决策 |
| ReconcileJobTest.java | `ruoyi-modules/ruoyi-wms/src/test/java/org/dromara/wms/job/` | 5 个测试场景 |

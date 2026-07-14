# 卡片 5：波次划分 AI 影子模式

> WMS-AI 学习文档 · 卡片 5
> 路径：study/card-05-wave-ai-shadow-mode.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

仓库每天有 1000 个出库单。如果一个一个拣货——拣货员跑 1000 趟，腿都跑断了。

"波次"就是把 1000 个单子打包成 50 批（每批 20 单），拣货员一趟同时拣 20 单的货，跑 50 趟就行。

传统 WMS 用**固定规则**分组（按订单类型、按目的地），问题是规则太死板——同一个仓里 A 区和 B 区的货混在一波，拣货员还是要跑两个区。

### 我们的解法

**规则引擎拍板 + AI 影子建议**：
- 规则引擎（按类型分组 + 每组 N 单切分）做实际执行——这个是"主链路"，必须稳定
- AI（DeepSeek）在后台分析同样订单，输出一个"更优分组方案"——但不执行，只展示
- 管理员对比两个方案，看 AI 建议是否更好，给 AI 攒数据

**为什么 AI 不直接执行**：波次分错会影响拣货效率（甚至漏单），AI 可能给出不合理分组（比如把 100 单放一波），太冒险。先"影子"攒数据，等 AI 建议被验证比规则好，再升级。

---

## 二、专业解析

### 2.1 宪法约束

```
A2【波次 AI 影子模式】波次 AI 在 MVP 内必须以影子模式运行：
规则引擎为主链路拍板者，AI 仅后台异步计算"建议波次"并输出离线对比报告；
AI 无决策权 / 无否决权 / 无阻塞权；达标前不得升级为决策方。
```

**专业解读**：
- **三无**（无决策权/无否决权/无阻塞权）= AI 的输出是"参考"不是"命令"
- 影子模式 = AI 做一套方案但不用，规则引擎做另一套方案且用，两者对比
- "达标前不得升级" = 需要积累足够数据证明 AI 比规则好，才能让 AI 参与决策

### 2.2 设计决策

```
卡片 5 进 MVP 的硬约束：AI 波次建议为旁路，规则引擎拍板，
持续攒历史波次特征供离线评估，达标后才允许 AI 升级为决策方。
```

---

## 三、代码实现 + 逐行解析

### 3.1 WaveService.java（核心）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/service/WaveService.java`

#### 3.1.1 规则引擎创建波次（主链路拍板者）

```java
@Transactional(rollbackFor = Exception.class)
public List<WmsWave> createWavesByRule(Long warehouseId, int maxOrdersPerWave) {
    // 查待预占的出库单 (status=0 新建)
    List<WmsOutboundOrder> orders = orderMapper.selectList(
        new LambdaQueryWrapper<WmsOutboundOrder>()
            .eq(WmsOutboundOrder::getWarehouseId, warehouseId)
            .eq(WmsOutboundOrder::getOrderStatus, 0)
            .orderByAsc(WmsOutboundOrder::getCreateTime));

    if (orders.isEmpty()) throw new ServiceException("无待波次的出库单");

    // 规则分组: 按 order_type 分组, 每组切 maxOrdersPerWave 单
    Map<String, List<WmsOutboundOrder>> byType = orders.stream()
        .collect(Collectors.groupingBy(WmsOutboundOrder::getOrderType));

    List<WmsWave> waves = new ArrayList<>();
    for (Map.Entry<String, List<WmsOutboundOrder>> entry : byType.entrySet()) {
        List<List<WmsOutboundOrder>> chunks = partition(entry.getValue(), maxOrdersPerWave);
        for (List<WmsOutboundOrder> chunk : chunks) {
            WmsWave wave = createWave(warehouseId, "RULE", chunk);
            waves.add(wave);
        }
    }
    return waves;
}
```

**白话文**：
1. 查这个仓库所有"新建状态"的出库单（还没被预占的）
2. 按订单类型分组（SALE 一组、TRANSFER 一组）
3. 每组内按 N 单切分（比如 20 单一波）
4. 每个切分组创建一个波次（写 `wms_wave` 表 + `wms_wave_order` 关联表）

**专业解读**：
- `@Transactional` 包整个方法——创建波次是 DB 操作（写 wave 表 + wave_order 表），不在事务内做 Redis/MQ（C2 宪法）
- `Collectors.groupingBy(orderType)` — 按类型分组，同类型的单子放一波（减少拣货差异）
- `partition(list, size)` — 切分工具，比如 100 单按 20 一切 = 5 波

#### 3.1.2 AI 影子建议（旁路，不执行）

```java
public String generateAiSuggestion(Long warehouseId) {
    try {
        List<WmsOutboundOrder> orders = orderMapper.selectList(
            new LambdaQueryWrapper<WmsOutboundOrder>()
                .eq(WmsOutboundOrder::getWarehouseId, warehouseId)
                .eq(WmsOutboundOrder::getOrderStatus, 0)
                .orderByAsc(WmsOutboundOrder::getCreateTime));

        if (orders.isEmpty()) return "无待波次订单";

        // 限制传给 AI 的订单数(防 token 超限)
        if (orders.size() > 20) orders = orders.subList(0, 20);

        // 构建订单摘要 (精简, 节省 token)
        List<Map<String, Object>> orderSummary = orders.stream().map(o -> {
            Map<String, Object> m = new HashMap<>();
            m.put("orderId", o.getId());
            m.put("orderNo", o.getOrderNo());
            m.put("orderType", o.getOrderType());
            m.put("totalQty", o.getTotalQty());
            return m;
        }).collect(Collectors.toList());

        String prompt = """
            你是WMS波次规划AI助手。以下是待波次的出库单列表:
            %s
            请给出最优波次划分方案(按订单类型/数量均衡/减少拣货路径的原则分组)。
            输出JSON格式:
            {"waves":[{"waveName":"波次1","orderIds":[1,2,3],"reason":"分组理由"},...]}
            """.formatted(JSONUtil.toJsonStr(orderSummary));

        log.info("AI wave suggestion start, kv {} {}",
            LogKv.kv("warehouseId", warehouseId), LogKv.kv("orderCount", orders.size()));

        String response = chatClientBuilder.build()
            .prompt()
            .user(prompt)
            .call()
            .content();

        if (response == null || response.isBlank()) {
            return "AI 返回空内容, 可能 token 不足或模型超时, 请稍后重试";
        }

        log.info("AI wave suggestion generated, kv {} {}",
            LogKv.kv("warehouseId", warehouseId), LogKv.kv("responseLen", response.length()));
        return response;
    } catch (Exception e) {
        log.warn("AI wave suggestion fail (shadow mode, non-blocking), kv {} err {}",
            LogKv.kv("warehouseId", warehouseId), e.getMessage());
        return "AI建议生成失败: " + e.getMessage();
    }
}
```

**白话文**：
1. 查同样的订单（和规则引擎查的是同一批）
2. 限制最多 20 单发给 AI（防 token 超限——100 单的 JSON 可能超 DeepSeek 的 max_tokens）
3. 构建精简摘要（只发 orderId/orderNo/orderType/totalQty，不发整行数据）
4. 构建提示词："你是波次规划助手，分析这些订单，给出分组方案"
5. 调 DeepSeek → AI 返回 JSON 格式的建议波次方案
6. **注意：返回的是字符串，不写 wms_wave 表！**（A2 三无：无决策权）

**专业解读**（A2 宪法落地）：
- `generateAiSuggestion` 返回 `String`，不写任何表、不调 `createWave`
- `try-catch` 包住 → AI 失败返回错误消息字符串，不抛异常（A2 无阻塞权）
- `orders.subList(0, 20)` — 限制 token，A3（Token 截断）
- 没有 `@Tool` 注解 → AI 不调用工具（纯推理，不需要查数据，数据已经在 prompt 里了）
- `response == null || response.isBlank()` — A3（模型超时降级），DeepSeek 可能返回 null

#### 3.1.3 策略对比（离线评估）

```java
public Map<String, Object> compareStrategies(Long warehouseId, int maxOrdersPerWave) {
    List<WmsWave> ruleWaves = createWavesByRule(warehouseId, maxOrdersPerWave);
    String aiSuggestion = generateAiSuggestion(warehouseId);

    Map<String, Object> result = new HashMap<>();
    result.put("ruleWaves", ruleWaves);
    result.put("ruleWaveCount", ruleWaves.size());
    result.put("aiSuggestion", aiSuggestion);
    result.put("aiDecisionWeight", 0);  // A2: MVP 内 AI 决策权重 = 0
    result.put("note", "影子模式: AI只输出建议, 规则引擎拍板");
    return result;
}
```

**白话文**：同时跑规则引擎和 AI，把两个方案并排输出，管理员看对比——规则创建了几个波次、AI 建议怎么分。`aiDecisionWeight=0` 明确标注"AI 说了不算"。

---

### 3.2 前端实现

**文件位置**：`ruoyi-plus-vben5-main/apps/web-antd/src/views/wms/wave/index.vue`

```vue
<!-- 规则建波按钮 -->
<Button type="primary" @click="openCreateModal">规则建波</Button>
<!-- AI 影子建议按钮 -->
<Button @click="openAiModal">AI 影子建议</Button>
```

**规则建波弹窗**：填仓库 ID + 每波最大单数 → 调 `POST /wms/wave/create-by-rule` → 波次创建成功，列表刷新

**AI 建议弹窗**：填仓库 ID → 调 `POST /wms/wave/ai-suggestion`（60 秒超时）→ 显示 AI 返回的 JSON 建议方案 → 底部标注：
```
⚠️ 影子模式: AI只输出建议, 规则引擎拍板, AI决策权重=0
```

---

## 四、实际运行效果

AI 分析了 20 条出库单（全是 SALE 类型），输出：
```json
{
  "waves": [
    {
      "waveName": "波次1",
      "orderIds": [9000000000001, 9000000000002, ..., 9000000000017],
      "reason": "所有订单均为SALE类型，按订单号连续性和数量均衡原则，将前10个订单合并为一个波次，减少拣货路径重复"
    },
    {
      "waveName": "波次2",
      "orderIds": [9000000000020, ..., 9000000000039],
      "reason": "剩余10个订单均为SALE类型，合并为第二个波次，保持波次内订单数量一致，按区域集中拣货减少路径交叉"
    }
  ]
}
```

**AI 比规则引擎"聪明"在哪**：AI 考虑了"订单号连续性"和"区域集中拣货"，而规则引擎只按订单类型切分。

---

## 五、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| A2 波次 AI 影子模式 | `generateAiSuggestion` 只返回字符串不写表；`aiDecisionWeight=0`；无决策权/否决权/阻塞权 |
| A1 AI 必须旁路 | AI 失败 try-catch 返回错误消息；不阻塞规则建波 |
| A3 AI 工程基线 | 限制 20 单防 token 超限；null 检查降级 |
| C2 禁大事务 | `createWavesByRule` 的 `@Transactional` 只包 DB（wave + wave_order），不含 Redis/MQ |

---

## 六、如何验证

```bash
# 1. 先建几个出库单（出库单管理页面建单）

# 2. 规则建波
curl -X POST "http://127.0.0.1:8080/wms/wave/create-by-rule?warehouseId=1&maxOrdersPerWave=20"

# 3. AI 影子建议
curl -X POST "http://127.0.0.1:8080/wms/wave/ai-suggestion?warehouseId=1"

# 4. 对比
curl -X POST "http://127.0.0.1:8080/wms/wave/compare?warehouseId=1&maxOrdersPerWave=20"
```

---

## 七、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| WaveService.java | `ruoyi-wms/src/main/java/org/dromara/wms/service/` | 规则建波 + AI 建议 + 对比 |
| WmsWaveController.java | `ruoyi-wms/src/main/java/org/dromara/wms/controller/` | 5 个端点 |
| WmsWave.java | `ruoyi-wms/src/main/java/org/dromara/wms/domain/` | 波次实体 |
| WmsWaveOrder.java | `ruoyi-wms/src/main/java/org/dromara/wms/domain/` | 波次-订单关联 |
| wms_wave.sql | `RuoYi-Vue-Plus-5.X/script/sql/` | DDL |
| wave/index.vue | `ruoyi-plus-vben5-main/apps/web-antd/src/views/wms/wave/` | 前端管理页 |

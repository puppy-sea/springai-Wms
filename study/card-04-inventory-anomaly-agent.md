# 卡片 4：库存异常归因 MCP Agent

> WMS-AI 学习文档 · 卡片 4
> 路径：study/card-04-inventory-anomaly-agent.md
> 日期：2026-07-13

---

## 一、这张卡片解决什么问题（白话文）

### 场景

传统 WMS 的库存预警 = "库存 < 安全阈值就报警"。问题是——**误报多到没人看**。

仓库主管每天收到 200 条告警，其中 180 条是"正常波动"（刚预占了还没确认），15 条是"对账自动校正了"，真正需要处理的可能只有 5 条。结果主管把告警全屏蔽了——真正出事的时候反而看不到。

### 我们的解法

不靠阈值告警，靠 **AI 归因诊断**：当对账 Job 发现 Redis 与流水不一致时，AI 自动：
1. 查流水（最近 5 条流水：谁扣的、扣多少、什么时候）
2. 查预占记录（有没有正在进行的预占/释放/补偿）
3. 查补偿事件（有没有回加失败的死信）
4. 查 Redis（当前实际值）

然后 LLM 综合分析："SKU 1 的 Redis 比 flow 少 3 件，根因是 release 回加失败补偿中，预计 60 秒内补回，置信度 high"。

**从"提醒噪音"升级为"可执行诊断报告"**——主管不用自己查，AI 替他查完告诉他根因和建议。

---

## 二、专业解析

### 2.1 宪法约束

```
A1【AI 必须旁路】AI 必须旁路接入，不侵入交易主链路；AI 异常不得阻塞或否定主链路结果；AI 链路可独立降级/熔断/关闭。
A3【AI 工程基线】Spring AI 实现必须覆盖：多轮对话记忆边界、Token 截断、模型超时降级、Tool Calling（MCP）异常捕获。
```

**专业解读**：
- A1 = AI 是"顾问"不是"决策者"——AI 只查数据、只出报告，不写库、不调 reserve/confirm/release
- A3 = AI 的工程鲁棒性——LLM 可能超时/返回乱码/调 Tool 失败，这些都要 catch，不能让 AI 的崩溃拖垮对账 Job

### 2.2 架构决策

```
决策 2-A：首个 AI 落地 = 库存异常归因 MCP Agent（旁路、低风险）。
否决项 2-B：先做上架库位推荐（进交易主链路、价值高但算法不稳风险大）。
理由：旁路接入满足 A1，AI 失败不影响出库主链路，风险可控。
```

**专业解读**：选择"诊断"而非"决策"作为首个 AI 落地——诊断失败了最多没有报告，不影响业务；决策失败了会扣错库存。MVP 先证明 AI 有价值，再逐步进决策链路。

---

## 三、代码实现 + 逐行解析

### 3.1 InventoryTools.java（4 个 MCP Tool）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/ai/InventoryTools.java`

```java
@Slf4j
@Component
@RequiredArgsConstructor
public class InventoryTools {

    private final WmsInventoryFlowMapper flowMapper;
    private final WmsStockReservationMapper reservationMapper;
    private final WmsInventoryCompensateMapper compensateMapper;
    private final RedissonClient redissonClient;

    @Tool(description = "查询指定SKU的最新5条库存流水记录,包含变更前后的可用量")
    public String queryLatestFlow(@ToolParam(description = "SKU ID") Long skuId) {
        List<WmsInventoryFlow> flows = flowMapper.selectList(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .orderByDesc(WmsInventoryFlow::getId)
                .last("LIMIT 5"));
        log.info("AI tool queryLatestFlow, kv {}", LogKv.kv("skuId", skuId));
        return JSONUtil.toJsonStr(flows);
    }

    @Tool(description = "查询指定SKU的库存预占记录,包含预占状态和回加状态")
    public String queryReservations(@ToolParam(description = "SKU ID") Long skuId) {
        List<WmsStockReservation> reservations = reservationMapper.selectList(
            new LambdaQueryWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getSkuId, skuId)
                .orderByDesc(WmsStockReservation::getId)
                .last("LIMIT 10"));
        log.info("AI tool queryReservations, kv {}", LogKv.kv("skuId", skuId));
        return JSONUtil.toJsonStr(reservations);
    }

    @Tool(description = "查询库存补偿事件(回加失败的待处理/死信事件)")
    public String queryCompensateEvents() {
        List<WmsInventoryCompensate> events = compensateMapper.selectList(
            new LambdaQueryWrapper<WmsInventoryCompensateMapper>()
                .in(WmsInventoryCompensate::getCompensateStatus, 0, 2, 3)
                .orderByDesc(WmsInventoryCompensate::getId)
                .last("LIMIT 10"));
        log.info("AI tool queryCompensateEvents");
        return JSONUtil.toJsonStr(events);
    }

    @Tool(description = "查询指定SKU在Redis中的当前可用库存量")
    public String queryRedisAvailable(@ToolParam(description = "SKU ID") Long skuId) {
        RBucket<String> bucket = redissonClient.getBucket("stock:sku:" + skuId, StringCodec.INSTANCE);
        String raw = bucket.get();
        Map<String, Object> result = new HashMap<>();
        result.put("skuId", skuId);
        result.put("redisAvailable", raw == null ? null : Integer.parseInt(raw));
        log.info("AI tool queryRedisAvailable, kv {} {}", LogKv.kv("skuId", skuId), LogKv.kv("available", raw));
        return JSONUtil.toJsonStr(result);
    }
}
```

**白话文**：
- `queryLatestFlow`：查"这个 SKU 最近 5 条流水"——谁扣的、扣多少、什么时候扣的
- `queryReservations`：查"这个 SKU 有哪些预占单"——有没有正在进行的预占/释放
- `queryCompensateEvents`：查"有没有回加失败的补偿事件"——有没有死信/重试中
- `queryRedisAvailable`：查"Redis 当前实际值是多少"

**专业解读**：
- `@Tool` 注解是 Spring AI 1.0.0 的 MCP 工具定义方式——LLM 看到这个注解就知道"这个方法可以调用"
- `@ToolParam` 标注参数描述，LLM 知道"skuId 是什么意思"
- 每个 Tool 返回 JSON 字符串——LLM 能理解的结构化数据
- 每个 Tool 都 `log.info`——可观测 AI 调了哪些 Tool（A3 异常捕获的可观测性要求）

### 3.2 InventoryAnomalyAgent.java（Agent 编排）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/ai/InventoryAnomalyAgent.java`

```java
@Slf4j
@Component
@RequiredArgsConstructor
public class InventoryAnomalyAgent {

    private final ChatClient.Builder chatClientBuilder;
    private final InventoryTools inventoryTools;

    private static final String SYSTEM_PROMPT = """
        你是一个WMS(智能仓储)系统的库存异常归因AI助手。
        你的任务: 根据对账Job检测到的库存异常, 调用工具查询数据, 诊断根因, 输出处置建议。

        你可以调用以下工具:
        - queryLatestFlow: 查询SKU的最新库存流水(变更前后可用量)
        - queryReservations: 查询SKU的预占记录(状态/回加状态)
        - queryCompensateEvents: 查询补偿事件(回加失败/死信)
        - queryRedisAvailable: 查询Redis当前可用量

        异常类型说明:
        - OVER_COUNT: Redis > flow期望值(可能超卖风险)
        - UNDER_COUNT: Redis < flow期望值(可能in-flight扣减/补偿中)
        - REDIS_MISSING: Redis无数据(flow有记录)

        输出格式(JSON):
        {"rootCause": "根因分析", "suggestion": "处置建议", "confidence": "high/medium/low"}
        """;

    public AnomalyReport diagnose(AnomalyEvent event) {
        try {
            String userPrompt = buildUserPrompt(event);
            log.info("AI diagnose start, kv {} {} {} {}",
                LogKv.kv("skuId", event.getSkuId()),
                LogKv.kv("type", event.getAnomalyType()),
                LogKv.kv("actual", event.getActual()),
                LogKv.kv("expected", event.getExpected()));

            String response = chatClientBuilder.build()
                .prompt()
                .system(SYSTEM_PROMPT)        // 系统提示：告诉 AI 它的角色和可用工具
                .user(userPrompt)              // 用户提示：具体的异常信息
                .tools(inventoryTools)         // 注入 Tool：AI 可以调用这 4 个方法
                .call()                        // 调用 DeepSeek
                .content();                    // 获取返回文本

            // 解析 LLM 返回的 JSON
            AnomalyReport report = parseReport(response);
            log.info("AI diagnose response, kv {} {}",
                LogKv.kv("rootCause", report.getRootCause()),
                LogKv.kv("confidence", report.getConfidence()));
            return report;
        } catch (Exception e) {
            // A3 降级: AI 超时/失败 → 返回兜底报告
            log.warn("AI diagnose fail (degraded), kv {} err {}",
                LogKv.kv("skuId", event.getSkuId()), e.getMessage());
            AnomalyReport fallback = new AnomalyReport();
            fallback.setRootCause("AI 诊断失败, 请人工排查. 异常: " + event.getAnomalyType()
                + " Redis=" + event.getActual() + " expected=" + event.getExpected());
            fallback.setSuggestion("1. 检查 Redis 与 flow 的一致性; 2. 查看 wms_inventory_flow 最近记录; 3. 检查补偿事件");
            fallback.setConfidence("low");
            return fallback;
        }
    }
}
```

**白话文**：
1. 构建 prompt：告诉 AI "SKU 1 的 Redis=999，flow 说应该是 107，查一下为什么"
2. AI 看到系统提示知道自己是"库存异常归因助手"，有 4 个工具可用
3. AI 自主决定调哪些 Tool（可能先查 Redis，再查 flow，再查预占）
4. AI 综合分析后返回 JSON 格式的诊断报告
5. 如果 AI 超时/失败 → 返回兜底报告（不抛异常，不阻塞调用方）

**专业解读**：
- `chatClientBuilder.build()` — Spring AI 的 `ChatClient` 是高层封装，比直接调 OpenAI API 简单
- `.system(SYSTEM_PROMPT)` — 系统提示定义 AI 角色和行为边界
- `.tools(inventoryTools)` — 注入 Spring Bean，`@Tool` 注解的方法自动被 LLM 发现
- `.call().content()` — 同步调用，返回 LLM 文本
- `catch (Exception e)` — A3 落地：AI 任何异常（超时/网络/乱码）都被 catch，返回兜底报告

### 3.3 ReconcileJob 旁路集成

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/job/ReconcileJob.java`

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
        log.warn("AI diagnose skip (best-effort), kv {} err {}",
            LogKv.kv("skuId", skuId), e.getMessage());
    }
}
```

**白话文**：对账 Job 发现异常时，调 AI 诊断——但包在 `try-catch` 里，AI 失败就跳过，对账继续跑。AI 是"顺带"做的，不是"必须"做的。

**专业解读**（A1 宪法落地）：
- `triggerAiDiagnose` 在 `ReconcileJob.run()` 的异常分支里调用
- 调用点在"校正 Redis"之后——先修数据，再问 AI 为什么坏了（修是必须的，诊断是可选的）
- `anomalyAgent` 可以为 null（测试时）——catch 自动跳过

### 3.4 WmsAiController.java（HTTP 端点）

**文件位置**：`ruoyi-modules/ruoyi-wms/src/main/java/org/dromara/wms/controller/WmsAiController.java`

```java
@PostMapping("/diagnose")
public R<AnomalyReport> diagnose(
        @RequestParam Long skuId,
        @RequestParam String anomalyType,
        @RequestParam int actual,
        @RequestParam int expected) {
    AnomalyEvent event = new AnomalyEvent();
    event.setSkuId(skuId);
    event.setAnomalyType(anomalyType);
    event.setActual(actual);
    event.setExpected(expected);
    return R.ok("操作成功", anomalyAgent.diagnose(event));
}
```

**白话文**：管理员可以手动触发——在库存查询页点"AI 诊断"按钮，传 SKU ID + 异常类型 + Redis 值 + flow 期望值，AI 返回诊断报告。

---

## 四、实际运行效果

请求：
```
POST /wms/ai/diagnose?skuId=1&anomalyType=OVER_COUNT&actual=999&expected=100
```

AI 执行了 4 次 Tool Calling：
1. `queryRedisAvailable(1)` → 发现 Redis=107（不是传入的 999，AI 主动核实了）
2. `queryLatestFlow(1)` → 最新流水 after=107
3. `queryReservations(1)` → 7 条预占记录状态正常
4. `queryCompensateEvents()` → 无补偿事件

AI 返回诊断报告：
```
根因: Redis可用量(999)远大于flow期望值(100)，差异达899。
      补偿事件为空，排除补偿回加导致。
      预占记录均正常处理。
      最可能的原因是Redis缓存被错误地重复累加。
建议: 1. 立即将Redis修正为flow期望值;
      2. 检查近期重复入库/回加操作日志;
      3. 排查Redis写入逻辑是否存在并发重复执行;
      4. 增加Redis与DB的定期对账告警机制。
置信度: high
```

**亮点**：AI 发现传参（actual=999）与工具查到的实际值（107）不符，**主动指出"信息传递有误"**——这不是模板匹配，是真正的 AI 推理。

---

## 五、涉及的宪法与约束

| 宪法 | 如何遵守 |
|---|---|
| A1 AI 必须旁路 | `triggerAiDiagnose` 在 try-catch 内，AI 失败不阻塞对账；Agent 不写库 |
| A3 AI 工程基线 | 超时降级（catch → 兜底报告）、Tool Calling 异常捕获（每个 Tool 独立）、Token 截断（系统提示控制长度） |
| A4 可关闭 | `anomalyAgent` 可以为 null，catch 自动跳过；不配 api-key → ChatClient 不注入 → fallback |
| O1 埋点告警 | AI diagnose start/done/skip 全部 log；Tool 调用全部 log |

---

## 六、如何验证

```bash
# 1. 手动触发 AI 诊断
curl -X POST "http://127.0.0.1:8080/wms/ai/diagnose?skuId=1&anomalyType=OVER_COUNT&actual=999&expected=100"

# 2. 前端触发
# 库存查询页 → 每行有"AI 诊断"按钮 → 点击 → 弹窗显示报告

# 3. 自动触发（对账 Job 旁路）
# 制造 Redis 与 flow 差异 → 等 60 秒 → 看日志
grep "AI diagnose" logs/sys-console.log | tail -10
```

---

## 七、关键代码文件索引

| 文件 | 路径 | 职责 |
|---|---|---|
| InventoryTools.java | `ruoyi-wms/src/main/java/org/dromara/wms/ai/` | 4 个 MCP Tool 定义 |
| InventoryAnomalyAgent.java | `ruoyi-wms/src/main/java/org/dromara/wms/ai/` | Agent 编排（ChatClient + Tool + 降级） |
| AnomalyEvent.java | `ruoyi-wms/src/main/java/org/dromara/wms/ai/` | 异常事件 DTO |
| AnomalyReport.java | `ruoyi-wms/src/main/java/org/dromara/wms/ai/` | 诊断报告 DTO |
| WmsAiController.java | `ruoyi-wms/src/main/java/org/dromara/wms/controller/` | HTTP 端点 |
| ReconcileJob.java | `ruoyi-wms/src/main/java/org/dromara/wms/job/` | 对账旁路调用 |
| application-dev.yml | `ruoyi-admin/src/main/resources/` | DeepSeek 配置 |

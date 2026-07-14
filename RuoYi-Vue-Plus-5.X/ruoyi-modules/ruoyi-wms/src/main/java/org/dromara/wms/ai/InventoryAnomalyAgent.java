package org.dromara.wms.ai;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.LogKv;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 库存异常归因 Agent
 * <p>
 * A1 旁路: 不写库, 不调 reserve/confirm/release, 纯只读诊断。
 * A3 降级: LLM 超时/失败 → 返回 "AI 诊断失败, 请人工排查"。
 * A4 可关闭: 不配 api-key → ChatClient 不注入 → fallback。
 */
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

    /**
     * 同步诊断(供 HTTP 端点调用)
     */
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
                .system(SYSTEM_PROMPT)
                .user(userPrompt)
                .tools(inventoryTools)
                .call()
                .content();

            log.info("AI diagnose response, kv {} {}", LogKv.kv("skuId", event.getSkuId()),
                LogKv.kv("responseLen", response != null ? response.length() : 0));

            AnomalyReport report = new AnomalyReport();
            report.setRawResponse(response);
            report.setDegraded(false);
            // 尝试解析 JSON, 失败则把 raw 当 rootCause
            try {
                var json = cn.hutool.json.JSONUtil.parseObj(response);
                report.setRootCause(json.getStr("rootCause", response));
                report.setSuggestion(json.getStr("suggestion", ""));
                report.setConfidence(json.getStr("confidence", "medium"));
            } catch (Exception e) {
                report.setRootCause(response);
                report.setSuggestion("");
                report.setConfidence("low");
            }
            return report;

        } catch (Exception e) {
            log.warn("AI diagnose fail (degraded), kv {} err {}",
                LogKv.kv("skuId", event.getSkuId()), e.getMessage());
            return degradedReport(event, e.getMessage());
        }
    }

    /**
     * 异步诊断(供 ReconcileJob 旁路调用, 不阻塞主链路)
     */
    public void diagnoseAsync(AnomalyEvent event) {
        CompletableFuture.supplyAsync(() -> diagnose(event))
            .orTimeout(30, TimeUnit.SECONDS)
            .thenAccept(report -> {
                if (report != null) {
                    log.info("AI diagnose async done, kv {} {}",
                        LogKv.kv("skuId", event.getSkuId()),
                        LogKv.kv("rootCause", report.getRootCause()));
                }
            })
            .exceptionally(e -> {
                log.warn("AI diagnose async timeout/error, kv {} err {}",
                    LogKv.kv("skuId", event.getSkuId()), e.getMessage());
                return null;
            });
    }

    private String buildUserPrompt(AnomalyEvent event) {
        return String.format(
            "SKU %d 出现库存异常: %s。Redis当前可用量=%d, flow期望值=%d。请调用工具查询该SKU的流水、预占记录、补偿事件和Redis值, 然后诊断根因并给出处置建议。",
            event.getSkuId(), event.getAnomalyType(), event.getActual(), event.getExpected()
        );
    }

    private AnomalyReport degradedReport(AnomalyEvent event, String error) {
        AnomalyReport report = new AnomalyReport();
        report.setDegraded(true);
        report.setRootCause("AI 诊断失败, 请人工排查。SKU=" + event.getSkuId()
            + " 异常=" + event.getAnomalyType()
            + " Redis=" + event.getActual()
            + " flow=" + event.getExpected());
        report.setSuggestion("1. 检查 wms_inventory_flow 最近流水\n2. 检查 wms_stock_reservation 预占状态\n3. 检查 wms_inventory_compensate 补偿事件\n4. 错误: " + error);
        report.setConfidence("low");
        report.setRawResponse("");
        return report;
    }
}

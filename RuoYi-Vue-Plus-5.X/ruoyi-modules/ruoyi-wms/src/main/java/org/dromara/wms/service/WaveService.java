package org.dromara.wms.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.ai.InventoryTools;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.*;
import org.dromara.wms.mapper.*;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 波次管理 + AI 影子模式
 * <p>
 * A2 影子模式: AI 只输出"建议波次"(存 ai_suggestion 字段), 规则引擎拍板.
 * AI 无决策权/无否决权/无阻塞权.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WaveService {

    private final WmsWaveMapper waveMapper;
    private final WmsWaveOrderMapper waveOrderMapper;
    private final WmsOutboundOrderMapper orderMapper;
    private final WmsOutboundOrderItemMapper itemMapper;
    private final org.springframework.ai.chat.client.ChatClient.Builder chatClientBuilder;

    /**
     * 规则引擎创建波次 (主链路拍板者)
     * 规则: 按 warehouse_id + order_type 分组, 每组最多 maxOrders 单
     */
    @Transactional(rollbackFor = Exception.class)
    public List<WmsWave> createWavesByRule(Long warehouseId, int maxOrdersPerWave) {
        // 查待预占的出库单 (status=0 新建)
        List<WmsOutboundOrder> orders = orderMapper.selectList(
            new LambdaQueryWrapper<WmsOutboundOrder>()
                .eq(WmsOutboundOrder::getWarehouseId, warehouseId)
                .eq(WmsOutboundOrder::getOrderStatus, 0)
                .orderByAsc(WmsOutboundOrder::getCreateTime));

        if (orders.isEmpty()) {
            throw new ServiceException("无待波次的出库单");
        }

        // 规则分组: 按 order_type 分组, 每组切 maxOrdersPerWave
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
        log.info("waves created by rule, kv {} {} {}", LogKv.kv("warehouseId", warehouseId),
            LogKv.kv("waveCount", waves.size()), LogKv.kv("orderCount", orders.size()));
        return waves;
    }

    /**
     * AI 影子模式: 异步生成"建议波次"方案 (不执行, 只存 ai_suggestion)
     * <p>
     * A2: AI 无决策权, 只输出建议, 存入波次的 ai_suggestion 字段供离线评估
     */
    public String generateAiSuggestion(Long warehouseId) {
        try {
            List<WmsOutboundOrder> orders = orderMapper.selectList(
                new LambdaQueryWrapper<WmsOutboundOrder>()
                    .eq(WmsOutboundOrder::getWarehouseId, warehouseId)
                    .eq(WmsOutboundOrder::getOrderStatus, 0)
                    .orderByAsc(WmsOutboundOrder::getCreateTime));

            if (orders.isEmpty()) return "无待波次订单";

            // 限制传给 AI 的订单数(防 token 超限)
            if (orders.size() > 20) {
                orders = orders.subList(0, 20);
            }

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

            log.info("AI wave suggestion start, kv {} {}", LogKv.kv("warehouseId", warehouseId), LogKv.kv("orderCount", orders.size()));

            String response = chatClientBuilder.build()
                .prompt()
                .user(prompt)
                .call()
                .content();

            if (response == null || response.isBlank()) {
                return "AI 返回空内容, 可能 token 不足或模型超时, 请稍后重试";
            }

            log.info("AI wave suggestion generated, kv {} {}", LogKv.kv("warehouseId", warehouseId), LogKv.kv("responseLen", response.length()));
            return response;
        } catch (Exception e) {
            log.warn("AI wave suggestion fail (shadow mode, non-blocking), kv {} err {}",
                LogKv.kv("warehouseId", warehouseId), e.getMessage());
            return "AI建议生成失败: " + e.getMessage();
        }
    }

    /**
     * 对比: 规则波次 vs AI建议 (离线评估用)
     */
    public Map<String, Object> compareStrategies(Long warehouseId, int maxOrdersPerWave) {
        List<WmsWave> ruleWaves = createWavesByRule(warehouseId, maxOrdersPerWave);
        String aiSuggestion = generateAiSuggestion(warehouseId);

        Map<String, Object> result = new HashMap<>();
        result.put("ruleWaves", ruleWaves);
        result.put("ruleWaveCount", ruleWaves.size());
        result.put("aiSuggestion", aiSuggestion);
        result.put("aiDecisionWeight", 0); // A2: MVP 内 AI 决策权重 = 0
        result.put("note", "影子模式: AI只输出建议, 规则引擎拍板");
        return result;
    }

    // ---- helpers ----

    private WmsWave createWave(Long warehouseId, String strategy, List<WmsOutboundOrder> orders) {
        WmsWave wave = new WmsWave();
        wave.setWaveNo("WV" + IdUtil.getSnowflakeNextIdStr());
        wave.setWaveName("波次-" + orders.get(0).getOrderType() + "-" + wave.getWaveNo().substring(8));
        wave.setWarehouseId(warehouseId);
        wave.setWaveStatus(0);
        wave.setOrderCount(orders.size());
        wave.setTotalQty(orders.stream().mapToInt(o -> o.getTotalQty() == null ? 0 : o.getTotalQty()).sum());
        wave.setStrategy(strategy);
        waveMapper.insert(wave);

        for (WmsOutboundOrder order : orders) {
            WmsWaveOrder wo = new WmsWaveOrder();
            wo.setWaveId(wave.getId());
            wo.setOrderId(order.getId());
            wo.setOrderNo(order.getOrderNo());
            waveOrderMapper.insert(wo);
        }
        return wave;
    }

    private <T> List<List<T>> partition(List<T> list, int size) {
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            result.add(list.subList(i, Math.min(i + size, list.size())));
        }
        return result;
    }
}

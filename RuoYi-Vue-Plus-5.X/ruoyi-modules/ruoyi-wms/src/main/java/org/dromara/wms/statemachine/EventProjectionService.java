package org.dromara.wms.statemachine;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsInventoryFlow;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 事件溯源投影服务 (卡片11)
 * <p>
 * 当前状态 = 事件(flow)回放投影
 * <p>
 * C3 宪法: flow 单向追加不可变, 此服务从 flow 重建当前库存状态
 * 用于: 对账 Job 重建 / 崩溃恢复 / 审计回放
 *
 * @author wms-ai
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventProjectionService {

    private final WmsInventoryFlowMapper flowMapper;

    /**
     * 从 flow 回放重建某 SKU 的当前 available
     * <p>
     * 逻辑: 取该 SKU 最新一条 flow 的 after_available_qty 即为当前值
     * (flow 每条记录的是操作后的快照, 最新一条 = 最新状态)
     *
     * @param skuId SKU ID
     * @return 投影出的当前 available, 无 flow 返回 0
     */
    public int projectAvailable(Long skuId) {
        WmsInventoryFlow latest = flowMapper.selectOne(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .orderByDesc(WmsInventoryFlow::getId)
                .last("LIMIT 1"));
        if (latest == null || latest.getAfterAvailableQty() == null) {
            log.info("projection: no flow for sku, kv {}", LogKv.kv("skuId", skuId));
            return 0;
        }
        return latest.getAfterAvailableQty();
    }

    /**
     * 从 flow 回放重建某 SKU 的完整状态快照 (含 available + total)
     *
     * @param skuId SKU ID
     * @return {available, total, lastFlowId, lastFlowTime}
     */
    public Map<String, Object> projectFullState(Long skuId) {
        WmsInventoryFlow latest = flowMapper.selectOne(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .orderByDesc(WmsInventoryFlow::getId)
                .last("LIMIT 1"));
        Map<String, Object> state = new HashMap<>();
        if (latest == null) {
            state.put("available", 0);
            state.put("total", 0);
            state.put("lastFlowId", null);
            state.put("lastFlowTime", null);
            state.put("flowCount", 0);
            return state;
        }
        state.put("available", latest.getAfterAvailableQty());
        state.put("total", latest.getAfterTotalQty());
        state.put("lastFlowId", latest.getId());
        state.put("lastFlowTime", latest.getCreateTime());
        // 统计该 SKU 的 flow 总数 (审计用)
        Long count = flowMapper.selectCount(
            new LambdaQueryWrapper<WmsInventoryFlow>().eq(WmsInventoryFlow::getSkuId, skuId));
        state.put("flowCount", count);
        log.info("projection full state, kv {} {} {}",
            LogKv.kv("skuId", skuId),
            LogKv.kv("available", state.get("available")),
            LogKv.kv("flowCount", count));
        return state;
    }

    /**
     * 回放某 SKU 最近 N 条 flow (审计/调试用)
     */
    public List<WmsInventoryFlow> replayHistory(Long skuId, int limit) {
        return flowMapper.selectList(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .orderByDesc(WmsInventoryFlow::getId)
                .last("LIMIT " + limit));
    }
}

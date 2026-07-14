package org.dromara.wms.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsInventoryCompensate;
import org.dromara.wms.domain.WmsInventoryFlow;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.mapper.WmsInventoryCompensateMapper;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring AI Tool: 库存查询工具供 LLM 调用
 * <p>
 * 使用 @Tool 注解, Spring AI 1.0.0 自动发现注册。
 */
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
        return cn.hutool.json.JSONUtil.toJsonStr(flows);
    }

    @Tool(description = "查询指定SKU的库存预占记录,包含预占状态和回加状态")
    public String queryReservations(@ToolParam(description = "SKU ID") Long skuId) {
        List<WmsStockReservation> reservations = reservationMapper.selectList(
            new LambdaQueryWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getSkuId, skuId)
                .orderByDesc(WmsStockReservation::getId)
                .last("LIMIT 10"));
        log.info("AI tool queryReservations, kv {}", LogKv.kv("skuId", skuId));
        return cn.hutool.json.JSONUtil.toJsonStr(reservations);
    }

    @Tool(description = "查询库存补偿事件(回加失败的待处理/死信事件)")
    public String queryCompensateEvents() {
        List<WmsInventoryCompensate> events = compensateMapper.selectList(
            new LambdaQueryWrapper<WmsInventoryCompensate>()
                .in(WmsInventoryCompensate::getCompensateStatus, 0, 2, 3)
                .orderByDesc(WmsInventoryCompensate::getId)
                .last("LIMIT 10"));
        log.info("AI tool queryCompensateEvents");
        return cn.hutool.json.JSONUtil.toJsonStr(events);
    }

    @Tool(description = "查询指定SKU在Redis中的当前可用库存量")
    public String queryRedisAvailable(@ToolParam(description = "SKU ID") Long skuId) {
        RBucket<String> bucket = redissonClient.getBucket("stock:sku:" + skuId, StringCodec.INSTANCE);
        String raw = bucket.get();
        Map<String, Object> result = new HashMap<>();
        result.put("skuId", skuId);
        result.put("redisAvailable", raw == null ? null : Integer.parseInt(raw));
        log.info("AI tool queryRedisAvailable, kv {} {}", LogKv.kv("skuId", skuId), LogKv.kv("available", raw));
        return cn.hutool.json.JSONUtil.toJsonStr(result);
    }
}

package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.R;
import org.dromara.wms.domain.WmsInventory;
import org.dromara.wms.domain.WmsInventoryFlow;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.dromara.wms.mapper.WmsInventoryMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.web.bind.annotation.*;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * 强制对账管理端点 (C1-fix: preview + confirm 两阶段, 防 flow 过时误砍)
 */
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/reconcile")
public class WmsReconcileController {

    private final WmsInventoryFlowMapper flowMapper;
    private final WmsInventoryMapper inventoryMapper;
    private final RedissonClient redisson;

    /**
     * C1-fix 阶段1: preview — 返回当前 flow/Redis 状态 + flowId (供 confirm 校验)
     */
    @SaCheckLogin
    @GetMapping("/preview")
    public R<Map<String, Object>> preview(
            @RequestParam Long skuId,
            @RequestParam(required = false) Long warehouseId,
            @RequestParam(required = false) Long ownerId,
            @RequestParam(required = false) String goodsStatus) {
        WmsInventoryFlow latest = getLatestFlow(skuId, warehouseId, ownerId, goodsStatus);
        if (latest == null) return R.fail("无 flow 记录");
        String key = "stock:sku:" + skuId;
        String raw = redisson.<String>getBucket(key, StringCodec.INSTANCE).get();
        int actual = (raw == null) ? 0 : Integer.parseInt(raw);
        int expected = latest.getAfterAvailableQty() == null ? 0 : latest.getAfterAvailableQty();
        Map<String, Object> result = new HashMap<>();
        result.put("skuId", skuId);
        result.put("flowId", latest.getId());
        result.put("actual", actual);
        result.put("expected", expected);
        result.put("diff", actual - expected);
        result.put("flowCreateTime", latest.getCreateTime());
        result.put("message", actual != expected ? "差异 " + (actual - expected) + ", 确认后执行 force" : "无差异");
        return R.ok(result);
    }

    /**
     * C1-fix 阶段2: force — 必须带 preview 返回的 flowId, 执行前重新校验 flowId 仍是最新的
     */
    @SaCheckLogin
    @PostMapping("/force")
    public R<Map<String, Object>> force(
            @RequestParam Long skuId,
            @RequestParam Long flowId,
            @RequestParam(required = false) Long warehouseId,
            @RequestParam(required = false) Long ownerId,
            @RequestParam(required = false) String goodsStatus) {
        // C1-fix: 重新取最新 flow, 校验 flowId 仍匹配 (防 preview 后 flow 已过时)
        WmsInventoryFlow latest = getLatestFlow(skuId, warehouseId, ownerId, goodsStatus);
        if (latest == null) return R.fail("无 flow 记录");
        if (!latest.getId().equals(flowId)) {
            return R.fail("flow 已过时(有新 flow 写入), 请重新 preview。最新 flowId=" + latest.getId() + " 传入 flowId=" + flowId);
        }
        int expected = latest.getAfterAvailableQty() == null ? 0 : latest.getAfterAvailableQty();
        String key = "stock:sku:" + skuId;
        RBucket<String> bucket = redisson.getBucket(key, StringCodec.INSTANCE);
        String raw = bucket.get();
        int actual = (raw == null) ? 0 : Integer.parseInt(raw);
        Map<String, Object> result = new HashMap<>();
        result.put("skuId", skuId);
        result.put("actual", actual);
        result.put("expected", expected);
        result.put("diff", actual - expected);
        if (actual != expected) {
            // H2-fix: 先改 DB(CAS), 成功才改 Redis
            WmsInventory inv = inventoryMapper.selectOne(
                new LambdaQueryWrapper<WmsInventory>()
                    .eq(WmsInventory::getSkuId, skuId)
                    .eq(warehouseId != null, WmsInventory::getWarehouseId, warehouseId)
                    .eq(ownerId != null, WmsInventory::getOwnerId, ownerId)
                    .eq(goodsStatus != null, WmsInventory::getGoodsStatus, goodsStatus)
                    .last("LIMIT 1"));
            if (inv != null) {
                int affected = inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
                    .eq(WmsInventory::getId, inv.getId())
                    .eq(WmsInventory::getVersion, inv.getVersion())
                    .set(WmsInventory::getAvailableQty, expected)
                    .set(WmsInventory::getVersion, inv.getVersion() + 1));
                if (affected == 0) {
                    return R.fail("wms_inventory CAS 失败(version 已变), 请重新 preview");
                }
            }
            // H2-fix2: 写一条 force-reconcile 修正 flow (成为最新真源, 防对账撤销 force 修正)
            WmsInventoryFlow forceFlow = new WmsInventoryFlow();
            forceFlow.setFlowNo("F" + IdUtil.getSnowflakeNextIdStr());
            forceFlow.setBizNo("FORCE-RECONCILE");
            forceFlow.setBizType("ADJUST");
            forceFlow.setOperationType(actual > expected ? "DECREASE" : "INCREASE");
            forceFlow.setSkuId(skuId);
            forceFlow.setWarehouseId(warehouseId);
            forceFlow.setOwnerId(ownerId);
            forceFlow.setGoodsStatus(goodsStatus);
            forceFlow.setChangeQty(expected - actual);
            forceFlow.setBeforeAvailableQty(actual);
            forceFlow.setAfterAvailableQty(expected);
            forceFlow.setBeforeTotalQty(0);
            forceFlow.setAfterTotalQty(0);
            forceFlow.setRemark("force reconcile: from=" + actual + " to=" + expected);
            flowMapper.insert(forceFlow);
            // Redis 后改 (DB flow 已成真源)
            bucket.set(String.valueOf(expected));
            result.put("corrected", true);
            log.warn("force reconcile done, kv {} {} {} from={} to={}",
                skuId, flowId, warehouseId, actual, expected);
        } else {
            result.put("corrected", false);
        }
        // H2-fix: DB CAS 已成功但 Redis set 失败时, 返回告警 (不静默成功)
        // 注意: bucket.set 不抛异常时到这里是正常路径; 若 Redis 不可达会抛 RuntimeException
        return R.ok(result);
    }

    private WmsInventoryFlow getLatestFlow(Long skuId, Long warehouseId, Long ownerId, String goodsStatus) {
        // H1-fix: 若未指定维度但该 SKU 有多库存桶, 拒绝 (防串桶)
        if (warehouseId == null || ownerId == null || goodsStatus == null) {
            Long bucketCount = inventoryMapper.selectCount(
                new LambdaQueryWrapper<WmsInventory>().eq(WmsInventory::getSkuId, skuId));
            if (bucketCount != null && bucketCount > 1) {
                throw new org.dromara.common.core.exception.ServiceException(
                    "SKU " + skuId + " 有 " + bucketCount + " 个库存桶, 必须指定 warehouseId+ownerId+goodsStatus");
            }
        }
        return flowMapper.selectOne(
            new LambdaQueryWrapper<WmsInventoryFlow>()
                .eq(WmsInventoryFlow::getSkuId, skuId)
                .eq(warehouseId != null, WmsInventoryFlow::getWarehouseId, warehouseId)
                .eq(ownerId != null, WmsInventoryFlow::getOwnerId, ownerId)
                .eq(goodsStatus != null, WmsInventoryFlow::getGoodsStatus, goodsStatus)
                .orderByDesc(WmsInventoryFlow::getId).last("LIMIT 1"));
    }
}

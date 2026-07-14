package org.dromara.wms.job;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.ai.AnomalyEvent;
import org.dromara.wms.ai.InventoryAnomalyAgent;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsInventory;
import org.dromara.wms.domain.WmsInventoryFlow;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.dromara.wms.mapper.WmsInventoryMapper;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * 对账 Job (C4): 以 wms_inventory_flow 为真源, 校正 Redis available。
 * <p>
 * 保守策略(MVP 防超卖):
 *  - Redis &gt; 期望(over-count, 危险=超卖) → 自动向下校正 Redis + 同步 wms_inventory + 记对账 flow。
 *  - Redis &lt; 期望(under-count, 可能是 in-flight 扣减未落 flow) → 只告警, 不自动上调(避免误判导致超卖)。
 *  - Redis == 期望 → 跳过。
 * 不碰 ES(C6); wms_inventory 用 CAS 不用行锁(C1); flow 仅追加(C3)。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class ReconcileJob {

    private final WmsInventoryFlowMapper flowMapper;
    private final WmsInventoryMapper inventoryMapper;
    private final RedissonClient redisson;
    private final InventoryAnomalyAgent anomalyAgent;

    public ReconcileJob(WmsInventoryFlowMapper flowMapper, WmsInventoryMapper inventoryMapper,
                         RedissonClient redisson, InventoryAnomalyAgent anomalyAgent) {
        this.flowMapper = flowMapper;
        this.inventoryMapper = inventoryMapper;
        this.redisson = redisson;
        this.anomalyAgent = anomalyAgent;
    }

    private static final long SINCE_MIN = 30L;
    /** A2 quiet-guard: 最近 N 秒有 flow 的 SKU 视为 active(可能在途), 只检测不自动向下校正 */
    private static final long QUIET_SEC = 60L;

    /**
     * 每 60 秒对账一次 (初始延迟 90s)
     */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 90_000L)
    public void run() {
        Date since = new Date(System.currentTimeMillis() - SINCE_MIN * 60_000L);
        List<WmsInventoryFlow> latest = flowMapper.selectLatestPerSku(since);
        if (latest.isEmpty()) {
            return;
        }
        int down = 0, under = 0, ok = 0, activeSkip = 0;
        long quietThreshold = System.currentTimeMillis() - QUIET_SEC * 1000L;
        for (WmsInventoryFlow f : latest) {
            Integer expected = f.getAfterAvailableQty();
            if (expected == null || f.getSkuId() == null) {
                continue;
            }
            // A2 quiet-guard: 最近 QUIET_SEC 有 flow 视为 active(可能在途/跨订单竞态), 只检测不自动改
            // v3: create_time=null 也视为 active(保守, 不砍)
            boolean active = f.getCreateTime() == null || f.getCreateTime().getTime() > quietThreshold;
            String key = "stock:sku:" + f.getSkuId();
            RBucket<String> bucket = redisson.getBucket(key, StringCodec.INSTANCE);
            String raw = bucket.get();
            Integer actual = (raw == null) ? null : Integer.parseInt(raw);
            if (actual == null) {
                bucket.set(String.valueOf(expected));
                syncInventory(f, expected);
                log.warn("reconcile: redis missing, rebuild, kv {} {}", LogKv.kv("sku", f.getSkuId()), LogKv.kv("set", expected));
                triggerAiDiagnose(f.getSkuId(), "REDIS_MISSING", 0, expected);
                down++;
                continue;
            }
            if (actual > expected) {
                if (active) {
                    // A2: active SKU 不自动向下(防跨订单竞态砍合法回加), 只告警
                    log.warn("reconcile: over-count but ACTIVE skip, kv {} {} {}", LogKv.kv("sku", f.getSkuId()),
                        LogKv.kv("actual", actual), LogKv.kv("expected", expected));
                    triggerAiDiagnose(f.getSkuId(), "OVER_COUNT", actual, expected);
                    activeSkip++;
                } else {
                    // quiet SKU: 安全向下校正(无在途, 防超卖)
                    bucket.set(String.valueOf(expected));
                    syncInventory(f, expected);
                    insertReconcileFlow(f, actual, expected, expected - actual);
                    log.warn("reconcile: over-count corrected DOWN (quiet), kv {} {} {}",
                        LogKv.kv("sku", f.getSkuId()), LogKv.kv("from", actual), LogKv.kv("to", expected));
                    triggerAiDiagnose(f.getSkuId(), "OVER_COUNT", actual, expected);
                    down++;
                }
            } else if (actual < expected) {
                log.warn("reconcile: under-count (skip up-correct), kv {} {} {}",
                    LogKv.kv("sku", f.getSkuId()), LogKv.kv("actual", actual), LogKv.kv("expected", expected));
                triggerAiDiagnose(f.getSkuId(), "UNDER_COUNT", actual, expected);
                under++;
            } else {
                ok++;
            }
        }
        if (down + under + activeSkip > 0) {
            log.info("reconcile job done, kv {} {} {} {}", LogKv.kv("ok", ok), LogKv.kv("downCorrected", down),
                LogKv.kv("underSkip", under), LogKv.kv("activeSkip", activeSkip));
        }
    }

    /**
     * A1 旁路: AI 归因诊断 (best-effort, 不阻塞主链路, 失败只告警)
     */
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
            log.warn("AI diagnose skip (best-effort), kv {} err {}", LogKv.kv("skuId", skuId), e.getMessage());
        }
    }

    private void syncInventory(WmsInventoryFlow f, Integer expected) {
        // B2: 带 version CAS 更新, 防多实例对账互相覆盖
        WmsInventory inv = inventoryMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsInventory>()
                .eq(WmsInventory::getSkuId, f.getSkuId())
                .eq(WmsInventory::getWarehouseId, f.getWarehouseId())
                .eq(WmsInventory::getOwnerId, f.getOwnerId())
                .eq(WmsInventory::getGoodsStatus, f.getGoodsStatus())
                .last("LIMIT 1"));
        if (inv == null) {
            log.warn("reconcile: wms_inventory row missing, skip sync, kv {}", LogKv.kv("sku", f.getSkuId()));
            return;
        }
        inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
            .eq(WmsInventory::getId, inv.getId())
            .eq(WmsInventory::getVersion, inv.getVersion())
            .set(WmsInventory::getAvailableQty, expected)
            .set(WmsInventory::getVersion, inv.getVersion() + 1));
    }

    private void insertReconcileFlow(WmsInventoryFlow f, Integer actual, Integer expected, int diff) {
        WmsInventoryFlow r = new WmsInventoryFlow();
        r.setFlowNo("F" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr());
        r.setBizNo("RECONCILE");
        r.setBizType("ADJUST");
        r.setOperationType(diff < 0 ? "DECREASE" : "INCREASE");
        r.setWarehouseId(f.getWarehouseId());
        r.setOwnerId(f.getOwnerId());
        r.setProductId(f.getProductId());
        r.setSkuId(f.getSkuId());
        r.setCategoryId(f.getCategoryId());
        r.setGoodsStatus(f.getGoodsStatus());
        r.setChangeQty(diff);
        r.setBeforeAvailableQty(actual);
        r.setAfterAvailableQty(expected);
        r.setRemark("reconcile auto down-correct");
        flowMapper.insert(r);
    }
}

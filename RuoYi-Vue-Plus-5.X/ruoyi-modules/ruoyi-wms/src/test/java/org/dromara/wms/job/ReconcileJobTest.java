package org.dromara.wms.job;

import org.dromara.wms.domain.WmsInventory;
import org.dromara.wms.domain.WmsInventoryFlow;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.dromara.wms.mapper.WmsInventoryMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 对账 Job 测试
 *
 * @author wms-ai
 */
class ReconcileJobTest extends WmsJobTestBase {

    private static final String K1 = "stock:sku:1";
    private static final String MARKER = "JOB-RECON-";

    private ReconcileJob job;
    private WmsInventoryFlowMapper flowMapper;
    private WmsInventoryMapper inventoryMapper;

    @BeforeEach
    void setUp() {
        flowMapper = mapper(WmsInventoryFlowMapper.class);
        inventoryMapper = mapper(WmsInventoryMapper.class);
        // AI agent 传 null (测试不触发 AI, triggerAiDiagnose 内部 catch 会跳过)
        job = new ReconcileJob(flowMapper, inventoryMapper, redisson, null);
        physicalDelete("DELETE FROM wms_inventory_flow WHERE biz_no = '" + MARKER + "BASE'");
        physicalDelete("DELETE FROM wms_inventory_flow WHERE biz_no = 'RECONCILE' AND remark LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_inventory WHERE sku_id = 1 AND owner_id = 1 AND warehouse_id = 1");
    }

    @AfterEach
    void tearDown() {
        redisson.getKeys().delete(K1);
        physicalDelete("DELETE FROM wms_inventory_flow WHERE biz_no = '" + MARKER + "BASE'");
        physicalDelete("DELETE FROM wms_inventory_flow WHERE biz_no = 'RECONCILE' AND remark LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_inventory WHERE sku_id = 1 AND owner_id = 1 AND warehouse_id = 1");
    }

    @Test
    void reconcile_over_count_corrected_down() {
        // flow 真值 after_available=97, Redis 故意 100(over=超卖风险), wms_inventory=100
        seedFlow(97);
        seedInventory(100);
        bucket(K1).set("100");

        job.run();

        assertEquals(97, Integer.parseInt(bucket(K1).get()), "over-count 应向下校正到 97(防超卖)");
        WmsInventory inv = loadInventory();
        assertEquals(97, inv.getAvailableQty(), "wms_inventory.available 应同步 97");
    }

    @Test
    void reconcile_under_count_skipped() {
        // flow 真值 97, Redis 90(under, 可能 in-flight 扣减) -> 不自动上调
        seedFlow(97);
        seedInventory(90);
        bucket(K1).set("90");

        job.run();

        assertEquals(90, Integer.parseInt(bucket(K1).get()), "under-count 不应自动上调(避免误判超卖)");
    }

    @Test
    void reconcile_match_no_change() {
        seedFlow(97);
        seedInventory(97);
        bucket(K1).set("97");

        job.run();

        assertEquals(97, Integer.parseInt(bucket(K1).get()), "一致时不动");
    }

    @Test
    void reconcile_redis_missing_rebuild() {
        seedFlow(97);
        seedInventory(100);
        redisson.getKeys().delete(K1); // Redis 缺失

        job.run();

        assertEquals(97, Integer.parseInt(bucket(K1).get()), "Redis 缺失应按 flow 重建为 97");
        assertNull(null);
    }

    @Test
    void reconcile_active_sku_over_count_skipped_a2() {
        // A2 quiet-guard: active SKU (recent flow) over-count -> 不自动砍(防跨订单竞态空卖)
        seedFlowActive(97);  // create_time=now (active)
        seedInventory(100);
        bucket(K1).set("100");

        job.run();

        assertEquals(100, Integer.parseInt(bucket(K1).get()), "active SKU over-count 不得自动砍");
    }

    // ---- helpers ----

    private void seedFlow(int afterAvailable) {
        WmsInventoryFlow f = new WmsInventoryFlow();
        f.setFlowNo("F-" + MARKER + System.nanoTime());
        f.setBizNo(MARKER + "BASE");
        f.setBizType("OUTBOUND");
        f.setOperationType("LOCK");
        f.setWarehouseId(1L);
        f.setOwnerId(1L);
        f.setProductId(1L);
        f.setSkuId(1L);
        f.setGoodsStatus("GOOD");
        f.setChangeQty(-3);
        f.setBeforeAvailableQty(afterAvailable + 3);
        f.setAfterAvailableQty(afterAvailable);
        f.setBeforeTotalQty(100);
        f.setAfterTotalQty(100);
        // quiet-guard: create_time 设为 120s 前(quiet), 让对账 auto-down 生效
        f.setCreateTime(new Date(System.currentTimeMillis() - 120_000L));
        flowMapper.insert(f);
    }

    /** A2: active flow (create_time=now), 对账应跳过 auto-down */
    private void seedFlowActive(int afterAvailable) {
        WmsInventoryFlow f = new WmsInventoryFlow();
        f.setFlowNo("F-" + MARKER + System.nanoTime());
        f.setBizNo(MARKER + "ACT");
        f.setBizType("OUTBOUND");
        f.setOperationType("LOCK");
        f.setWarehouseId(1L);
        f.setOwnerId(1L);
        f.setProductId(1L);
        f.setSkuId(1L);
        f.setGoodsStatus("GOOD");
        f.setChangeQty(-3);
        f.setBeforeAvailableQty(afterAvailable + 3);
        f.setAfterAvailableQty(afterAvailable);
        f.setCreateTime(new Date());  // active (now)
        flowMapper.insert(f);
    }

    private void seedInventory(int available) {
        WmsInventory inv = new WmsInventory();
        inv.setWarehouseId(1L);
        inv.setOwnerId(1L);
        inv.setProductId(1L);
        inv.setSkuId(1L);
        inv.setGoodsStatus("GOOD");
        inv.setTotalQty(100);
        inv.setAvailableQty(available);
        inv.setLockedQty(0);
        inv.setFrozenQty(0);
        inv.setVersion(0);
        inv.setStatus(1);
        inventoryMapper.insert(inv);
    }

    private WmsInventory loadInventory() {
        return inventoryMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsInventory>()
                .eq(WmsInventory::getSkuId, 1L)
                .eq(WmsInventory::getWarehouseId, 1L)
                .eq(WmsInventory::getOwnerId, 1L));
    }
}

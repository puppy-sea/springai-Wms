package org.dromara.wms.job;

import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.dromara.wms.domain.WmsInventoryCompensate;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.mapper.WmsInventoryCompensateMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.dromara.wms.redis.dto.ReserveItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * R1 补偿 Job 测试
 *
 * @author wms-ai
 */
class CompensateJobTest extends WmsJobTestBase {

    private static final String K1 = "stock:sku:1";
    private static final String MARKER = "JOB-COMP-";

    private CompensateJob job;
    private WmsInventoryCompensateMapper compensateMapper;
    private WmsStockReservationMapper reservationMapper;

    @BeforeEach
    void setUp() {
        compensateMapper = mapper(WmsInventoryCompensateMapper.class);
        reservationMapper = mapper(WmsStockReservationMapper.class);
        job = new CompensateJob(compensateMapper, reservationMapper, luaExecutor);
        bucket(K1).set("97");
        // A1: 清理幂等 Lua reverted 标记 (含上次跑残留的 24h 标记)
        redisson.getKeys().deleteByPattern("reservation:*");
        physicalDelete("DELETE FROM wms_inventory_compensate WHERE biz_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @AfterEach
    void tearDown() {
        redisson.getKeys().delete(K1);
        // A1: 清理幂等 Lua 的 reverted 标记 + reservation 缓存 (多测试方法共用 orderId 会残留)
        redisson.getKeys().deleteByPattern("reservation:*");
        physicalDelete("DELETE FROM wms_inventory_compensate WHERE biz_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @Test
    void compensate_reverts_redis_and_marks_done() {
        // reservation 已释放(status=4, revert_applied=0), Redis=97(预占扣3后回加失败), payload 回加3
        Long resId = seedReleasedReservation();
        WmsInventoryCompensate ev = seedCompensateEvent(resId, "[{\"skuId\":1,\"qty\":3}]");

        String result = job.process(ev);
        assertEquals("OK", result);

        assertEquals(100, Integer.parseInt(bucket(K1).get()), "Redis 97 + 回加3 = 100");
        assertEquals(1, reservationMapper.selectById(resId).getRevertApplied(), "revert_applied 应置 1");
        assertEquals(1, compensateMapper.selectById(ev.getId()).getCompensateStatus(), "事件应 status=1");
    }

    @Test
    void compensate_idempotent_no_double_incrby() {
        Long resId = seedReleasedReservation();
        WmsInventoryCompensate ev = seedCompensateEvent(resId, "[{\"skuId\":1,\"qty\":3}]");

        job.process(ev); // 97 -> 100
        assertEquals(100, Integer.parseInt(bucket(K1).get()));

        // 重置事件为待处理, 同 reservation(revert_applied 已 1) 再跑 -> SKIP, 不重复回加
        compensateMapper.update(null, new LambdaUpdateWrapper<WmsInventoryCompensate>()
            .eq(WmsInventoryCompensate::getId, ev.getId())
            .set(WmsInventoryCompensate::getCompensateStatus, 0));
        String r2 = job.process(ev);
        assertEquals("SKIP", r2);
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "二次不得重复回加");
    }

    @Test
    void compensate_dead_letter_after_max_retry() {
        Long resId = seedReleasedReservation();
        // 非法 payload -> JSONUtil.toList 抛 -> Lua 路径失败 -> 重试
        WmsInventoryCompensate ev = seedCompensateEvent(resId, "not-a-json");
        ev.setMaxRetry(2);
        ev.setRetryCount(1); // 再失败一次即达 maxRetry=2 -> 死信
        compensateMapper.updateById(ev);

        String r = job.process(ev);
        assertEquals("FAIL", r);
        assertEquals(3, compensateMapper.selectById(ev.getId()).getCompensateStatus(), "达 maxRetry 应死信 status=3");
        assertNotEquals(1, reservationMapper.selectById(resId).getRevertApplied(), "失败时 revert_applied 应回退 0");
        // Redis 不变(回加未成功)
        assertEquals(97, Integer.parseInt(bucket(K1).get()));
    }

    @Test
    void compensate_retries_when_not_yet_max() {
        Long resId = seedReleasedReservation();
        WmsInventoryCompensate ev = seedCompensateEvent(resId, "not-a-json");
        ev.setMaxRetry(5);
        ev.setRetryCount(1);
        compensateMapper.updateById(ev);

        String r = job.process(ev);
        assertEquals("FAIL", r);
        WmsInventoryCompensate ev2 = compensateMapper.selectById(ev.getId());
        assertEquals(0, ev2.getCompensateStatus(), "未达 maxRetry 应仍 status=0(待重试)");
        assertEquals(2, ev2.getRetryCount(), "retry_count 应 +1");
    }

    // ---- helpers ----

    private Long seedReleasedReservation() {
        WmsStockReservation r = new WmsStockReservation();
        r.setReservationNo("RN-" + MARKER + System.nanoTime());
        r.setBizNo(MARKER + "B");
        r.setOrderId(9000L);
        r.setOrderNo("ON-" + MARKER);
        r.setWarehouseId(1L);
        r.setOwnerId(1L);
        r.setProductId(1L);
        r.setSkuId(1L);
        r.setGoodsStatus("GOOD");
        r.setRequestQty(3);
        r.setReservedQty(3);
        r.setReservationStatus(4); // RELEASED
        r.setVersion(0);
        r.setIdempotentKey(MARKER + "B-" + System.nanoTime());
        r.setExpireTime(new Date());
        r.setLastOp("RELEASE");
        r.setRevertApplied(0);
        r.setReleaseEventId("EVT-" + MARKER + System.nanoTime());
        reservationMapper.insert(r);
        return r.getId();
    }

    private WmsInventoryCompensate seedCompensateEvent(Long resId, String payload) {
        WmsInventoryCompensate c = new WmsInventoryCompensate();
        c.setEventId("EVT-" + MARKER + System.nanoTime());
        c.setEventType("RELEASE_REVERT_PENDING");
        c.setBizKey(MARKER + "B-" + System.nanoTime());
        c.setReservationId(resId);
        c.setOrderId(9000L);
        c.setPayload(payload);
        c.setCompensateStatus(0);
        c.setMaxRetry(5);
        c.setSlaDeadline(new Date(System.currentTimeMillis() + 60_000L));
        c.setNextRetryAt(new Date());
        compensateMapper.insert(c);
        return c;
    }

    @SuppressWarnings("unused")
    private static void unused() {
        // 抑制 ReserveItem 未使用 import
        ReserveItem x = new ReserveItem(1L, 1);
        JSONUtil.toJsonStr(List.of(x));
    }
}

package org.dromara.wms.job;

import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.mapper.WmsOutboundOrderMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * TTL 释放 Job 测试
 *
 * @author wms-ai
 */
class TtlReleaseJobTest extends WmsJobTestBase {

    private static final String K1 = "stock:sku:1";
    private static final String MARKER = "JOB-TTL-";

    private TtlReleaseJob job;
    private WmsStockReservationMapper reservationMapper;
    private WmsOutboundOrderMapper orderMapper;

    @BeforeEach
    void setUp() {
        reservationMapper = mapper(WmsStockReservationMapper.class);
        orderMapper = mapper(WmsOutboundOrderMapper.class);
        job = new TtlReleaseJob(reservationMapper, orderMapper, reservationService);
        bucket(K1).set("97");
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order WHERE order_no LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @AfterEach
    void tearDown() {
        redisson.getKeys().delete(K1);
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order WHERE order_no LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @Test
    void ttl_releases_expired_pending() {
        Long orderId = seedOrder(2);
        seedReservation(orderId, new Date(System.currentTimeMillis() - 60_000L)); // 已过期

        job.run();

        assertEquals(6, orderMapper.selectById(orderId).getOrderStatus(), "order 应取消(6)");
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "available 应回加 97->100");
        WmsStockReservation res = reservationMapper.selectList(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getOrderId, orderId)).get(0);
        assertEquals(4, res.getReservationStatus(), "reservation 应 RELEASED(4)");
    }

    @Test
    void ttl_skips_already_confirmed() {
        // order 已 confirm(3), 过期 PENDING reservation 残留(异常态) -> release 被 CAS 拒, 不报错
        Long orderId = seedOrder(3);
        seedReservation(orderId, new Date(System.currentTimeMillis() - 60_000L));
        bucket(K1).set("97");

        job.run(); // 不应抛异常, order 仍 3, Redis 不变

        assertEquals(3, orderMapper.selectById(orderId).getOrderStatus(), "已确认单不应被释放");
        assertEquals(97, Integer.parseInt(bucket(K1).get()), "已确认单 Redis 不回加");
    }

    private Long seedOrder(int status) {
        WmsOutboundOrder o = new WmsOutboundOrder();
        o.setOrderNo(MARKER + "O" + System.nanoTime());
        o.setBizNo(MARKER + "B");
        o.setOrderType("SALE");
        o.setWarehouseId(1L);
        o.setOwnerId(1L);
        o.setOrderStatus(status);
        o.setTotalItemCount(1);
        o.setTotalQty(3);
        o.setPreOccupySuccess(status >= 2 ? 1 : 0);
        orderMapper.insert(o);
        return o.getId();
    }

    private void seedReservation(Long orderId, Date expireTime) {
        WmsStockReservation r = new WmsStockReservation();
        r.setReservationNo("RN-" + MARKER + System.nanoTime());
        r.setBizNo(MARKER + "B");
        r.setOrderId(orderId);
        r.setOrderNo(MARKER + "O");
        r.setWarehouseId(1L);
        r.setOwnerId(1L);
        r.setProductId(1L);
        r.setSkuId(1L);
        r.setGoodsStatus("GOOD");
        r.setRequestQty(3);
        r.setReservedQty(3);
        r.setReservationStatus(1); // PENDING
        r.setVersion(0);
        r.setIdempotentKey(MARKER + "B-" + System.nanoTime());
        r.setExpireTime(expireTime);
        r.setLastOp("PREEMPT");
        r.setRevertApplied(0);
        reservationMapper.insert(r);
    }
}

package org.dromara.wms.mapper;

import org.dromara.wms.DbTestBase;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsStockReservation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * CAS 乐观锁单测 (行级 reservation + 订单级 outbound_order)
 * <p>
 * Handoff-1 DoD-7: 同 version 二次 UPDATE 返回 affected=0。
 *
 * @author wms-ai
 */
class WmsCasTest extends DbTestBase {

    private static final String MARKER = "TESTCAS-";

    private WmsStockReservationMapper reservationMapper;
    private WmsOutboundOrderMapper orderMapper;

    @BeforeEach
    void setUp() {
        reservationMapper = mapper(WmsStockReservationMapper.class);
        orderMapper = mapper(WmsOutboundOrderMapper.class);
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order WHERE biz_no LIKE '" + MARKER + "%'");
    }

    @AfterEach
    void tearDown() {
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order WHERE biz_no LIKE '" + MARKER + "%'");
    }

    @Test
    void reservation_cas_firstSucceeds_secondZero() {
        Long id = insertReservation(MARKER + "R1", 1);
        Date now = new Date();

        // 首次 CAS: PENDING(1) -> CONFIRMED(3), version 0 -> 1
        int affected = reservationMapper.casUpdateStatus(id, 1, 3, 0, "CONFIRM", now, null);
        assertEquals(1, affected, "首次 CAS 应成功");

        WmsStockReservation after = reservationMapper.selectById(id);
        assertEquals(3, after.getReservationStatus());
        assertEquals(1, after.getVersion(), "version 应自增");
        assertEquals("CONFIRM", after.getLastOp());
        assertNotNull(after.getConfirmTime(), "confirm_time 应被写入");

        // 二次 CAS (用旧 version=0): affected=0, 状态已变
        int affected2 = reservationMapper.casUpdateStatus(id, 1, 3, 0, "CONFIRM", now, null);
        assertEquals(0, affected2, "旧 version 二次 CAS 应 affected=0");
    }

    @Test
    void reservation_cas_release_sets_release_time() {
        Long id = insertReservation(MARKER + "R2", 1);
        Date now = new Date();

        int affected = reservationMapper.casUpdateStatus(id, 1, 4, 0, "RELEASE", null, now);
        assertEquals(1, affected);

        WmsStockReservation after = reservationMapper.selectById(id);
        assertEquals(4, after.getReservationStatus(), "应转为 RELEASED(4)");
        assertEquals(1, after.getVersion());
        assertEquals("RELEASE", after.getLastOp());
        assertNotNull(after.getReleaseTime());
        assertNull(after.getConfirmTime(), "release 路径不应写 confirm_time");
    }

    @Test
    void order_cas_firstSucceeds_secondZero() {
        Long id = insertOrder(MARKER + "O1", 2);

        // 订单级 CAS: 预占成功(2) -> 拣货中(3)
        int affected = orderMapper.casUpdateOrderStatus(id, 2, 3, 0);
        assertEquals(1, affected);

        WmsOutboundOrder after = orderMapper.selectById(id);
        assertEquals(3, after.getOrderStatus());
        assertEquals(1, after.getVersion());

        // 旧 version 二次 CAS -> 0
        int affected2 = orderMapper.casUpdateOrderStatus(id, 2, 3, 0);
        assertEquals(0, affected2, "旧 version 二次 CAS 应 affected=0");
    }

    private Long insertReservation(String key, int status) {
        WmsStockReservation r = new WmsStockReservation();
        r.setReservationNo("RN-" + key);
        r.setBizNo(key);
        r.setOrderId(9001L);
        r.setOrderNo("ON-" + key);
        r.setOrderItemId(1L);
        r.setWarehouseId(1L);
        r.setOwnerId(1L);
        r.setProductId(1L);
        r.setSkuId(1L);
        r.setGoodsStatus("GOOD");
        r.setRequestQty(10);
        r.setReservedQty(10);
        r.setReservationStatus(status);
        r.setVersion(0);
        r.setIdempotentKey(key);
        reservationMapper.insert(r);
        return r.getId();
    }

    private Long insertOrder(String key, int status) {
        WmsOutboundOrder o = new WmsOutboundOrder();
        o.setOrderNo("ON-" + key);
        o.setBizNo(key);
        o.setOrderType("SALE");
        o.setWarehouseId(1L);
        o.setOwnerId(1L);
        o.setOrderStatus(status);
        o.setTotalItemCount(1);
        o.setTotalQty(10);
        o.setPreOccupySuccess(1);
        orderMapper.insert(o);
        return o.getId();
    }
}

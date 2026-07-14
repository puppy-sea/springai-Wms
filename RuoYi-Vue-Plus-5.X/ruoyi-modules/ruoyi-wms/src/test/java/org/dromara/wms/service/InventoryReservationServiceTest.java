package org.dromara.wms.service;

import com.baomidou.lock.LockTemplate;
import com.baomidou.lock.executor.RedissonLockExecutor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.DbTestBase;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsOutboundOrderItem;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.domain.bo.ConfirmRequest;
import org.dromara.wms.domain.bo.ReleaseRequest;
import org.dromara.wms.domain.bo.ReserveLine;
import org.dromara.wms.domain.bo.ReserveRequest;
import org.dromara.wms.domain.vo.ConfirmResult;
import org.dromara.wms.domain.vo.ReleaseResult;
import org.dromara.wms.domain.vo.ReserveResult;
import org.dromara.wms.mapper.WmsInventoryCompensateMapper;
import org.dromara.wms.mapper.WmsInventoryFlowMapper;
import org.dromara.wms.mapper.WmsOutboundOrderItemMapper;
import org.dromara.wms.mapper.WmsOutboundOrderMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.dromara.wms.redis.InventoryLuaExecutor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 核心预占服务集成测试 (Redis + DB 真打, 手动装配)
 * <p>
 * Handoff-2 DoD: reserve/confirm/release 端到端 + 幂等 + 缺货 + CAS 竞争。
 *
 * @author wms-ai
 */
@Tag("local")
class InventoryReservationServiceTest extends DbTestBase {

    private static RedissonClient redisson;
    private static InventoryLuaExecutor luaExecutor;
    private static LockTemplate lockTemplate;
    private static InventoryReservationService service;

    private static final String K1 = "stock:sku:1";
    private static final String K2 = "stock:sku:2";
    private static final String MARKER = "TESTH2-";

    @BeforeAll
    static void initService() {
        Config cfg = new Config();
        String host = System.getProperty("test.redis.host", "127.0.0.1");
        String port = System.getProperty("test.redis.port", "6379");
        String pwd = System.getProperty("test.redis.password", "");
        var single = cfg.useSingleServer().setAddress("redis://" + host + ":" + port);
        if (pwd != null && !pwd.isEmpty()) {
            single.setPassword(pwd);
        }
        redisson = Redisson.create(cfg);
        luaExecutor = new InventoryLuaExecutor(redisson, null);
        luaExecutor.init();

        RedissonLockExecutor executor = new RedissonLockExecutor(redisson);
        lockTemplate = new LockTemplate();
        lockTemplate.setExecutors(List.of(executor));
        lockTemplate.setProperties(new com.baomidou.lock.spring.boot.autoconfigure.Lock4jProperties());
        try {
            lockTemplate.afterPropertiesSet();
        } catch (Exception e) {
            throw new RuntimeException("LockTemplate afterPropertiesSet fail", e);
        }

        var txManager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource);
        IdempotentService idem = new org.dromara.wms.service.impl.IdempotentServiceImpl(
            mapper(org.dromara.wms.mapper.WmsIdempotentLogMapper.class), redisson);
        service = new org.dromara.wms.service.impl.InventoryReservationServiceImpl(
            idem, luaExecutor, lockTemplate, txManager,
            mapper(WmsStockReservationMapper.class),
            mapper(WmsOutboundOrderMapper.class),
            mapper(WmsOutboundOrderItemMapper.class),
            mapper(WmsInventoryFlowMapper.class),
            mapper(WmsInventoryCompensateMapper.class));
    }

    @AfterAll
    static void closeRedis() {
        if (redisson != null) {
            redisson.shutdown();
        }
    }

    @BeforeEach
    void seed() {
        bucket(K1).set("100");
        bucket(K2).set("50");
        cleanAll();
    }

    @AfterEach
    void cleanup() {
        redisson.getKeys().delete(K1, K2);
        cleanAll();
    }

    private void cleanAll() {
        physicalDelete("DELETE FROM wms_inventory_compensate WHERE biz_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_inventory_flow WHERE biz_no LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order_item WHERE order_no LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_outbound_order WHERE order_no LIKE '" + MARKER + "%'");
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @Test
    void reserve_ok_deducts_redis_and_persists() {
        Long orderId = insertOrder(MARKER + "O1");
        Long itemId = insertItem(orderId, MARKER + "O1", 1L, 3);

        ReserveResult r = service.reserve(newReserveRequest(orderId, MARKER + "O1", "B1", itemId, 1L, 3));

        assertNotNull(r);
        assertEquals(97, Integer.parseInt(bucket(K1).get()), "Redis available 应扣 3");
        WmsOutboundOrder order = mapper(WmsOutboundOrderMapper.class).selectById(orderId);
        assertEquals(2, order.getOrderStatus(), "order 应转为预占成功(2)");
        List<WmsStockReservation> rs = listReservations(orderId);
        assertEquals(1, rs.size());
        assertEquals(1, rs.get(0).getReservationStatus(), "reservation 应 PENDING(1)");
    }

    @Test
    void reserve_duplicate_replays_no_double_deduction() {
        Long orderId = insertOrder(MARKER + "O2");
        Long itemId = insertItem(orderId, MARKER + "O2", 1L, 3);
        ReserveRequest req = newReserveRequest(orderId, MARKER + "O2", "B2", itemId, 1L, 3);

        ReserveResult first = service.reserve(req);
        int afterFirst = Integer.parseInt(bucket(K1).get());
        assertEquals(97, afterFirst);

        ReserveResult second = service.reserve(req);
        assertEquals(first.getItems().size(), second.getItems().size());
        assertEquals(afterFirst, Integer.parseInt(bucket(K1).get()), "二次不得再扣");
    }

    @Test
    void reserve_insufficient_no_partial_deduction() {
        Long orderId = insertOrder(MARKER + "O3");
        Long itemId = insertItem(orderId, MARKER + "O3", 1L, 999);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.reserve(newReserveRequest(orderId, MARKER + "O3", "B3", itemId, 1L, 999)));
        assertEquals(40001, ex.getCode(), "应抛 STOCK_INSUFFICIENT");
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "Redis 不得被扣");
    }

    @Test
    void confirm_transitions_and_keeps_available() {
        Long orderId = insertOrder(MARKER + "O4");
        Long itemId = insertItem(orderId, MARKER + "O4", 1L, 3);
        service.reserve(newReserveRequest(orderId, MARKER + "O4", "B4", itemId, 1L, 3));
        assertEquals(97, Integer.parseInt(bucket(K1).get()));

        ConfirmResult r = service.confirm(newConfirmRequest(orderId, "B4"));
        assertNotNull(r);
        assertEquals(3, mapper(WmsOutboundOrderMapper.class).selectById(orderId).getOrderStatus(), "order 应确认(3)");
        assertEquals(97, Integer.parseInt(bucket(K1).get()), "confirm 不得动 available");
        assertEquals(3, listReservations(orderId).get(0).getReservationStatus(), "reservation 应 CONFIRMED(3)");
    }

    @Test
    void confirm_duplicate_rejected() {
        Long orderId = insertOrder(MARKER + "O5");
        Long itemId = insertItem(orderId, MARKER + "O5", 1L, 3);
        service.reserve(newReserveRequest(orderId, MARKER + "O5", "B5", itemId, 1L, 3));
        service.confirm(newConfirmRequest(orderId, "B5"));

        // 不同 businessNo 的二次 confirm -> 订单级 CAS 失败 -> ALREADY_CONFIRMED(40005) 或 幂等PROCESSING(40003)
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.confirm(newConfirmRequest(orderId, "B5-2")));
        assertTrue(ex.getCode() == 40005 || ex.getCode() == 40003, "应拒绝二次确认, code=" + ex.getCode());
    }

    @Test
    void release_reverts_available() {
        Long orderId = insertOrder(MARKER + "O6");
        Long itemId = insertItem(orderId, MARKER + "O6", 1L, 3);
        service.reserve(newReserveRequest(orderId, MARKER + "O6", "B6", itemId, 1L, 3));
        assertEquals(97, Integer.parseInt(bucket(K1).get()));

        ReleaseResult r = service.release(newReleaseRequest(orderId, "B6", "CANCEL"));
        assertNotNull(r);
        assertEquals(6, mapper(WmsOutboundOrderMapper.class).selectById(orderId).getOrderStatus(), "order 应取消(6)");
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "available 应回加到 100");
    }

    @Test
    void confirm_vs_release_concurrency_one_wins() throws InterruptedException {
        Long orderId = insertOrder(MARKER + "O7");
        Long itemId = insertItem(orderId, MARKER + "O7", 1L, 3);
        service.reserve(newReserveRequest(orderId, MARKER + "O7", "B7", itemId, 1L, 3));
        assertEquals(97, Integer.parseInt(bucket(K1).get()));

        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicReference<Throwable> confirmErr = new AtomicReference<>();
        AtomicReference<Throwable> releaseErr = new AtomicReference<>();
        AtomicReference<ConfirmResult> confirmOk = new AtomicReference<>();
        AtomicReference<ReleaseResult> releaseOk = new AtomicReference<>();

        Thread tConfirm = new Thread(() -> {
            try { start.await(); confirmOk.set(service.confirm(newConfirmRequest(orderId, "BC"))); }
            catch (Throwable t) { confirmErr.set(t); }
            finally { done.countDown(); }
        });
        Thread tRelease = new Thread(() -> {
            try { start.await(); releaseOk.set(service.release(newReleaseRequest(orderId, "BR", "CANCEL"))); }
            catch (Throwable t) { releaseErr.set(t); }
            finally { done.countDown(); }
        });
        tConfirm.start(); tRelease.start();
        start.countDown();
        done.await();

        int successCount = (confirmOk.get() != null ? 1 : 0) + (releaseOk.get() != null ? 1 : 0);
        assertEquals(1, successCount, "confirm/release 恰一个应成功");
        if (confirmOk.get() != null) {
            assertNotNull(releaseErr.get(), "release 应失败");
            assertNotEquals(100, Integer.parseInt(bucket(K1).get()), "confirm 赢, available 不回加");
        } else {
            assertNotNull(confirmErr.get(), "confirm 应失败");
            assertEquals(100, Integer.parseInt(bucket(K1).get()), "release 赢, available 回加");
        }
    }

    @Test
    void release_again_after_released_returns_success_a4() {
        // A4: 已释放单(status=6)的二次 release(不同 businessNo) -> markSuccess 返回成功, 不抛
        Long orderId = insertOrder(MARKER + "O8");
        Long itemId = insertItem(orderId, MARKER + "O8", 1L, 3);
        service.reserve(newReserveRequest(orderId, MARKER + "O8", "B8", itemId, 1L, 3));
        service.release(newReleaseRequest(orderId, "B8", "CANCEL"));
        assertEquals(100, Integer.parseInt(bucket(K1).get()));

        ReleaseResult r2 = service.release(newReleaseRequest(orderId, "B8-replay", "CANCEL"));
        assertNotNull(r2, "已释放单二次 release 应返回成功(幂等收口), 不抛");
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "不重复回加");
    }

    // ---- helpers ----

    private RBucket<String> bucket(String key) {
        return redisson.getBucket(key, StringCodec.INSTANCE);
    }

    private List<WmsStockReservation> listReservations(Long orderId) {
        return mapper(WmsStockReservationMapper.class).selectList(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getOrderId, orderId));
    }

    private ReserveRequest newReserveRequest(Long orderId, String orderNo, String bizNo, Long itemId, Long skuId, int qty) {
        ReserveRequest req = new ReserveRequest();
        req.setOrderId(orderId);
        req.setOrderNo(orderNo);
        req.setWarehouseId(1L);
        req.setOwnerId(1L);
        req.setBusinessNo(bizNo);
        req.setExpireSeconds(1800);
        ReserveLine line = new ReserveLine();
        line.setOrderItemId(itemId);
        line.setProductId(1L);
        line.setSkuId(skuId);
        line.setCategoryId(1L);
        line.setGoodsStatus("GOOD");
        line.setQty(qty);
        req.setLines(List.of(line));
        return req;
    }

    private Long insertOrder(String orderNo) {
        WmsOutboundOrder o = new WmsOutboundOrder();
        o.setOrderNo(orderNo);
        o.setBizNo(orderNo);
        o.setOrderType("SALE");
        o.setWarehouseId(1L);
        o.setOwnerId(1L);
        o.setOrderStatus(0);
        o.setTotalItemCount(1);
        o.setTotalQty(3);
        o.setPreOccupySuccess(0);
        mapper(WmsOutboundOrderMapper.class).insert(o);
        return o.getId();
    }

    private Long insertItem(Long orderId, String orderNo, Long skuId, int qty) {
        WmsOutboundOrderItem it = new WmsOutboundOrderItem();
        it.setOrderId(orderId);
        it.setOrderNo(orderNo);
        it.setLineNo(1);
        it.setProductId(1L);
        it.setSkuId(skuId);
        it.setCategoryId(1L);
        it.setGoodsStatus("GOOD");
        it.setRequestQty(qty);
        it.setItemStatus(0);
        mapper(WmsOutboundOrderItemMapper.class).insert(it);
        return it.getId();
    }

    private ConfirmRequest newConfirmRequest(Long orderId, String bizNo) {
        ConfirmRequest c = new ConfirmRequest();
        c.setOrderId(orderId);
        c.setBusinessNo(bizNo);
        return c;
    }

    private ReleaseRequest newReleaseRequest(Long orderId, String bizNo, String reason) {
        ReleaseRequest r = new ReleaseRequest();
        r.setOrderId(orderId);
        r.setBusinessNo(bizNo);
        r.setReason(reason);
        return r;
    }
}

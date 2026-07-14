package org.dromara.wms;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsOutboundOrderItem;
import org.dromara.wms.mapper.WmsOutboundOrderItemMapper;
import org.dromara.wms.mapper.WmsOutboundOrderMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.redisson.config.Config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP 端到端冒烟 (打运行中的 admin:8080, /wms/reservation/** 已加白名单, 免登录)
 * <p>
 * 验证 Controller + Service 经 HTTP 全链路: reserve/confirm/release + Redis 扣减/回加 + DB 状态。
 * 前置: admin 已启动且 application.yml security.excludes 含 /wms/reservation/**。
 *
 * @author wms-ai
 */
@Tag("local")
@Disabled("依赖运行中的 admin:8080 + security.excludes 临时加 /wms/reservation/**; 手动冒烟用, 不进默认回归")
class WmsHttpSmokeTest extends DbTestBase {

    private static final String BASE = "http://127.0.0.1:8080";
    private static final String K1 = "stock:sku:1";
    private static final String MARKER = "HTTPSMOKE-";

    private static RedissonClient redisson;
    private static HttpClient http;

    @BeforeAll
    static void initHttp() {
        Config cfg = new Config();
        String pwd = System.getProperty("test.redis.password", "");
        var single = cfg.useSingleServer().setAddress("redis://127.0.0.1:6379");
        if (pwd != null && !pwd.isEmpty()) {
            single.setPassword(pwd);
        }
        redisson = Redisson.create(cfg);
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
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
        cleanAll();
    }

    @AfterEach
    void cleanup() {
        redisson.getKeys().delete(K1);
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
    void reserve_via_http() throws Exception {
        Long orderId = insertOrder(MARKER + "O1");
        Long itemId = insertItem(orderId, MARKER + "O1", 1L, 3);
        assertEquals(100, redisAvailable(K1));

        JSONObject resp = httpPost("/wms/reservation/reserve", reserveBody(orderId, MARKER + "O1", "B1", itemId, 3));
        assertEquals(200, resp.getInt("code"), "reserve 失败: " + resp);

        assertEquals(97, redisAvailable(K1), "Redis 应扣到 97");
        assertEquals(2, orderStatus(orderId), "order 应预占成功(2)");
    }

    @Test
    void reserve_confirm_release_via_http() throws Exception {
        // ---- 订单 A: reserve -> confirm (confirm 是终态, available 不变) ----
        Long orderA = insertOrder(MARKER + "O2");
        Long itemA = insertItem(orderA, MARKER + "O2", 1L, 3);
        assertEquals(200, httpPost("/wms/reservation/reserve", reserveBody(orderA, MARKER + "O2", "B2", itemA, 3)).getInt("code"));
        assertEquals(97, redisAvailable(K1));
        assertEquals(2, orderStatus(orderA));

        String cb = JSONUtil.toJsonStr(java.util.Map.of("orderId", orderA, "businessNo", "B2"));
        assertEquals(200, httpPost("/wms/reservation/confirm", cb).getInt("code"), "confirm 失败");
        assertEquals(3, orderStatus(orderA), "order 应确认(3)");
        assertEquals(97, redisAvailable(K1), "confirm 不得动 available");

        // confirm 后再 release 应被拒 (H1 第三态: ORDER_ALREADY_CONFIRMED 40005)
        String rbA = JSONUtil.toJsonStr(java.util.Map.of("orderId", orderA, "businessNo", "B2-rel", "reason", "CANCEL"));
        JSONObject relA = httpPost("/wms/reservation/release", rbA);
        assertEquals(40005, relA.getInt("code"), "已确认单 release 应被拒: " + relA);

        // ---- 订单 B: reserve -> release (合法释放, available 回加) ----
        Long orderB = insertOrder(MARKER + "O3");
        Long itemB = insertItem(orderB, MARKER + "O3", 1L, 3);
        assertEquals(200, httpPost("/wms/reservation/reserve", reserveBody(orderB, MARKER + "O3", "B3", itemB, 3)).getInt("code"));
        assertEquals(94, redisAvailable(K1), "第二单再扣 3 -> 94");

        String rbB = JSONUtil.toJsonStr(java.util.Map.of("orderId", orderB, "businessNo", "B3", "reason", "CANCEL"));
        JSONObject relB = httpPost("/wms/reservation/release", rbB);
        assertEquals(200, relB.getInt("code"), "release 失败: " + relB);
        assertFalse(relB.getJSONObject("data").getBool("revertDeferred"), "回加应成功(非延迟)");
        assertEquals(6, orderStatus(orderB), "orderB 应取消(6)");
        assertEquals(97, redisAvailable(K1), "available 应回加 3 -> 97");
    }

    @Test
    void reserve_insufficient_via_http() throws Exception {
        Long orderId = insertOrder(MARKER + "O3");
        Long itemId = insertItem(orderId, MARKER + "O3", 1L, 999);

        JSONObject resp = httpPost("/wms/reservation/reserve", reserveBody(orderId, MARKER + "O3", "B3", itemId, 999));
        assertEquals(40001, resp.getInt("code"), "应返回 STOCK_INSUFFICIENT: " + resp);
        assertEquals(100, redisAvailable(K1), "Redis 不得被扣");
    }

    // ---- helpers ----

    private int redisAvailable(String key) {
        return Integer.parseInt(bucket(key).get());
    }

    private int orderStatus(Long orderId) {
        WmsOutboundOrder o = mapper(WmsOutboundOrderMapper.class).selectById(orderId);
        return o.getOrderStatus();
    }

    private RBucket<String> bucket(String key) {
        return redisson.getBucket(key, StringCodec.INSTANCE);
    }

    private String reserveBody(Long orderId, String orderNo, String bizNo, Long itemId, int qty) {
        LinkedHashMap<String, Object> line = new LinkedHashMap<>();
        line.put("orderItemId", itemId);
        line.put("productId", 1);
        line.put("skuId", 1);
        line.put("categoryId", 1);
        line.put("goodsStatus", "GOOD");
        line.put("qty", qty);
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", orderId);
        body.put("orderNo", orderNo);
        body.put("warehouseId", 1);
        body.put("ownerId", 1);
        body.put("businessNo", bizNo);
        body.put("expireSeconds", 1800);
        body.put("lines", List.of(line));
        return JSONUtil.toJsonStr(body);
    }

    private JSONObject httpPost(String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(BASE + path))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(15))
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        return JSONUtil.parseObj(resp.body());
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
}

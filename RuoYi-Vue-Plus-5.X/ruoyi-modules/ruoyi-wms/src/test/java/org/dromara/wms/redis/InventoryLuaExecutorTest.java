package org.dromara.wms.redis;

import cn.hutool.json.JSONUtil;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.utils.InventoryKeys;
import org.dromara.wms.redis.dto.ReleaseLuaResult;
import org.dromara.wms.redis.dto.ReserveItem;
import org.dromara.wms.redis.dto.ReserveLuaResult;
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

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * InventoryLuaExecutor 单测 (打本地 Redis, 不依赖 DB)
 * <p>
 * 覆盖 v2.0 §4 / Handoff-1 DoD-5:
 * 1. 库存充足返回 code=0 + before/after
 * 2. 不足返回 STOCK_INSUFFICIENT
 * 3. KEYS/items 错配返回 KEYS_ORDER_MISMATCH
 * 4. All-or-Nothing: 一足一不足则全不扣
 * 5. release 回加
 *
 * @author wms-ai
 */
@Tag("local")
class InventoryLuaExecutorTest {

    private static RedissonClient redisson;
    private static InventoryLuaExecutor executor;

    private static final String K1 = "stock:sku:1";
    private static final String K2 = "stock:sku:2";

    @BeforeAll
    static void setUpAll() {
        Config config = new Config();
        String host = System.getProperty("test.redis.host", "127.0.0.1");
        String port = System.getProperty("test.redis.port", "6379");
        String pwd = System.getProperty("test.redis.password", "");
        var single = config.useSingleServer().setAddress("redis://" + host + ":" + port);
        if (pwd != null && !pwd.isEmpty()) {
            single.setPassword(pwd);
        }
        redisson = Redisson.create(config);
        executor = new InventoryLuaExecutor(redisson, null);
        executor.init();
    }

    @AfterAll
    static void tearDownAll() {
        if (redisson != null) {
            redisson.shutdown();
        }
    }

    @BeforeEach
    void seed() {
        bucket(K1).set("100");
        bucket(K2).set("50");
    }

    @AfterEach
    void cleanup() {
        redisson.getKeys().delete(K1, K2, "reservation:R-TEST");
    }

    @Test
    void reserve_ok_returns_before_after() {
        InventoryKeys.Canonical c = InventoryKeys.build(Arrays.asList(
            new ReserveItem(1L, 3), new ReserveItem(2L, 2)));
        ReserveLuaResult r = executor.executeReserve(c.keys(), "R-TEST", "idem-1", 0, c.itemsJson(), null);

        assertEquals(0, r.getCode());
        assertEquals(2, r.getItems().size());
        // 按 skuId 排序后: sku1 在前
        assertEquals(100, r.getItems().get(0).getBefore());
        assertEquals(97, r.getItems().get(0).getAfter());
        assertEquals(50, r.getItems().get(1).getBefore());
        assertEquals(48, r.getItems().get(1).getAfter());
    }

    @Test
    void reserve_insufficient_throws() {
        InventoryKeys.Canonical c = InventoryKeys.build(List.of(new ReserveItem(1L, 999)));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> executor.executeReserve(c.keys(), "R-INS", "idem-2", 0, c.itemsJson(), null));
        // 40001 = STOCK_INSUFFICIENT
        assertEquals(40001, ex.getCode());
    }

    @Test
    void reserve_keysMismatch_throws() {
        // 故意传与 items 序不一致的 KEYS (bypass InventoryKeys 的排序)
        // items: [{1,3},{2,2}]  keys: [stock:sku:2, stock:sku:1]  → KEYS[1]=stock:sku:2 != stock:sku:1
        List<String> wrongKeys = Arrays.asList(K2, K1);
        String itemsJson = JSONUtil.toJsonStr(Arrays.asList(
            new ReserveItem(1L, 3), new ReserveItem(2L, 2)));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> executor.executeReserve(wrongKeys, "R-MIS", "idem-3", 0, itemsJson, null));
        // 40012 = KEYS_ORDER_MISMATCH
        assertEquals(40012, ex.getCode());
    }

    @Test
    void reserve_allOrNothing_no_partial_deduction() {
        // sku1 足(3), sku2 不足(9999) → 整体失败, sku1 不得被扣
        InventoryKeys.Canonical c = InventoryKeys.build(Arrays.asList(
            new ReserveItem(1L, 3), new ReserveItem(2L, 9999)));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> executor.executeReserve(c.keys(), "R-AON", "idem-4", 0, c.itemsJson(), null));
        assertEquals(40001, ex.getCode());

        // 关键断言: sku1 仍为 100 (未发生部分扣减)
        int remain = Integer.parseInt(bucket(K1).get());
        assertEquals(100, remain, "All-or-Nothing 失败时不得部分扣减 sku1");
    }

    @Test
    void release_reverts_available() {
        // 先预占 3, 再释放回加 3, sku1 应回到 100
        InventoryKeys.Canonical c = InventoryKeys.build(List.of(new ReserveItem(1L, 3)));
        executor.executeReserve(c.keys(), "R-REL", "idem-5", 0, c.itemsJson(), null);
        assertEquals(97, Integer.parseInt(bucket(K1).get()));

        ReleaseLuaResult r = executor.executeRelease(c.keys(), "R-REL", c.itemsJson());
        assertEquals(0, r.getCode());
        assertEquals(100, Integer.parseInt(bucket(K1).get()));
    }

    @Test
    void reserve_partial_mismatch_does_not_corrupt() {
        // 二次确认: 错配场景下不得扣任何库存
        List<String> wrongKeys = Arrays.asList(K2, K1);
        String itemsJson = JSONUtil.toJsonStr(Arrays.asList(
            new ReserveItem(1L, 3), new ReserveItem(2L, 2)));
        assertThrows(ServiceException.class,
            () -> executor.executeReserve(wrongKeys, "R-MIS2", "idem-6", 0, itemsJson, null));
        assertTrue(Integer.parseInt(bucket(K1).get()) == 100
            && Integer.parseInt(bucket(K2).get()) == 50,
            "KEYS 错配时不得扣减任何库存");
    }

    @Test
    void release_idempotent_no_double_incrby_on_retry() {
        // A1: 同 reservationId 二次 release -> SETNX 标记命中, 不重复 INCRBY (防"超时但实际成功"超加)
        InventoryKeys.Canonical c = InventoryKeys.build(List.of(new ReserveItem(1L, 3)));
        org.dromara.wms.redis.dto.ReleaseLuaResult r1 = executor.executeRelease(c.keys(), "R-IDEM", c.itemsJson());
        assertEquals(0, r1.getCode());
        assertEquals(false, r1.getAlreadyReverted(), "首次应实际回加");
        assertEquals(103, Integer.parseInt(bucket(K1).get()), "100+3=103");

        // 二次(模拟补偿重试, 首次可能"超时但实际成功") -> alreadyReverted, 不再 INCRBY
        org.dromara.wms.redis.dto.ReleaseLuaResult r2 = executor.executeRelease(c.keys(), "R-IDEM", c.itemsJson());
        assertEquals(0, r2.getCode());
        assertEquals(true, r2.getAlreadyReverted(), "二次应命中幂等标记");
        assertEquals(103, Integer.parseInt(bucket(K1).get()), "不得重复回加(仍 103)");
    }

    @Test
    void reserve_fencing_blocks_when_owner_changed_a3() {
        // A3 硬 fencing: Redis owner key 已被接管(OTHER), 传 MY-TOKEN -> 原子校验失败, 不扣减
        redisson.getBucket("idem:idem-fence:owner", StringCodec.INSTANCE).set("OTHER-OWNER");
        InventoryKeys.Canonical c = InventoryKeys.build(List.of(new ReserveItem(1L, 3)));
        ServiceException ex = assertThrows(ServiceException.class,
            () -> executor.executeReserve(c.keys(), "R-FENCE", "idem-fence", 0, c.itemsJson(), "MY-TOKEN"));
        assertEquals(40003, ex.getCode(), "fencing 失败应抛 PROCESSING_IN_PROGRESS(40003)");
        assertEquals(100, Integer.parseInt(bucket(K1).get()), "fencing 失败不得扣减");
    }

    private RBucket<String> bucket(String key) {
        return redisson.getBucket(key, StringCodec.INSTANCE);
    }

}

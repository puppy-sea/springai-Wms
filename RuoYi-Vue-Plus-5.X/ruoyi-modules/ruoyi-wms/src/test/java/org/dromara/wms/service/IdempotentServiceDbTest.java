package org.dromara.wms.service;

import org.dromara.wms.DbTestBase;
import org.dromara.wms.domain.WmsIdempotentLog;
import org.dromara.wms.mapper.WmsIdempotentLogMapper;
import org.dromara.wms.service.dto.AcquireResult;
import org.dromara.wms.service.impl.IdempotentServiceImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 幂等服务 DB 单测 (uk_idempotent_key UNIQUE + R2 超时接管 + A3 fencing owner key)
 *
 * @author wms-ai
 */
class IdempotentServiceDbTest extends DbTestBase {

    private static final String MARKER = "TESTIDEM-";
    private static final String OTHER_OWNER = "OTHER-OWNER-FAKE";
    private static RedissonClient redisson;

    private IdempotentServiceImpl idempotentService;
    private WmsIdempotentLogMapper mapper;

    @BeforeAll
    static void initRedis() {
        Config cfg = new Config();
        String pwd = System.getProperty("test.redis.password", "");
        var single = cfg.useSingleServer().setAddress("redis://127.0.0.1:6379");
        if (pwd != null && !pwd.isEmpty()) {
            single.setPassword(pwd);
        }
        redisson = Redisson.create(cfg);
    }

    @AfterAll
    static void closeRedis() {
        if (redisson != null) {
            redisson.shutdown();
        }
    }

    @BeforeEach
    void setUp() {
        mapper = mapper(WmsIdempotentLogMapper.class);
        idempotentService = new IdempotentServiceImpl(mapper, redisson);
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
        redisson.getKeys().deleteByPattern("idem:" + MARKER + "*:owner");
    }

    @AfterEach
    void tearDown() {
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
        redisson.getKeys().deleteByPattern("idem:" + MARKER + "*:owner");
    }

    @Test
    void first_acquire_then_existing_replay() {
        String key = MARKER + "replay";
        AcquireResult first = idempotentService.tryAcquire(key, "BIZ-1", "PREEMPT");
        assertEquals(AcquireResult.FIRST, first.getState(), "首次应 FIRST");

        // 落成功结果
        idempotentService.markSuccess(key, "OK", "ok", "[{\"skuId\":1,\"qty\":3}]");

        // 二次请求命中已完成 → EXISTING, 原样回放首次结果
        AcquireResult second = idempotentService.tryAcquire(key, "BIZ-1", "PREEMPT");
        assertEquals(AcquireResult.EXISTING, second.getState());
        assertNotNull(second.getExisting());
        assertEquals("OK", second.getExisting().getResultCode());
        assertEquals(2, second.getExisting().getProcessStatus(), "应已 SUCCESS(2)");
    }

    @Test
    void unique_prevents_duplicate_during_processing() {
        String key = MARKER + "dup";
        AcquireResult first = idempotentService.tryAcquire(key, "BIZ-2", "PREEMPT");
        assertEquals(AcquireResult.FIRST, first.getState());

        // 未过期内的二次请求: 命中 UNIQUE 冲突 → 双检 → PROCESSING (不抛异常, 不重复执行)
        AcquireResult second = idempotentService.tryAcquire(key, "BIZ-2", "PREEMPT");
        assertEquals(AcquireResult.PROCESSING, second.getState(),
            "处理中未过期应返回 PROCESSING, 而非再次 FIRST");
    }

    @Test
    void verifyOwnership_false_after_takeover_a3() {
        // A3 fencing: tryAcquire 后自己仍是 owner; owner 被接管(变更)后 verifyOwnership=false
        String key = MARKER + "fence";
        AcquireResult first = idempotentService.tryAcquire(key, "BIZ-F", "PREEMPT");
        assertEquals(AcquireResult.FIRST, first.getState());
        assertTrue(idempotentService.verifyOwnership(key), "自己应仍是 owner");
        physicalDelete("UPDATE wms_idempotent_log SET owner_instance = '" + OTHER_OWNER + "' WHERE idempotent_key = '" + key + "'");
        assertFalse(idempotentService.verifyOwnership(key), "owner 变更后应 false (被接管, 旧实例须 abort)");
    }

    @Test
    void takeover_when_processing_expired() {
        String key = MARKER + "takeover";
        AcquireResult first = idempotentService.tryAcquire(key, "BIZ-3", "PREEMPT");
        assertEquals(AcquireResult.FIRST, first.getState());

        // 模拟原持有方失联: 把记录置为已过期 + 他人持有
        physicalDelete("UPDATE wms_idempotent_log SET processing_expire_at = DATE_SUB(NOW(), INTERVAL 30 SECOND), "
            + "owner_instance = '" + OTHER_OWNER + "' WHERE idempotent_key = '" + key + "'");

        // 重试请求发现 PROCESSING 已超时 → casTakeover 抢占
        AcquireResult after = idempotentService.tryAcquire(key, "BIZ-3", "PREEMPT");
        assertEquals(AcquireResult.TAKEOVER, after.getState(), "超时应被本实例接管");

        WmsIdempotentLog row = idempotentService.load(key);
        assertNotNull(row);
        assertNotEquals(OTHER_OWNER, row.getOwnerInstance(), "owner 应已换为当前实例");
    }

    @Test
    void takeover_failed_when_others_already_took() {
        String key = MARKER + "takeover-fail";
        idempotentService.tryAcquire(key, "BIZ-4", "PREEMPT");
        // 置为过期 + 他人持有
        physicalDelete("UPDATE wms_idempotent_log SET processing_expire_at = DATE_SUB(NOW(), INTERVAL 30 SECOND), "
            + "owner_instance = '" + OTHER_OWNER + "' WHERE idempotent_key = '" + key + "'");
        // 第一个请求抢占成功
        idempotentService.tryAcquire(key, "BIZ-4", "PREEMPT");

        // 紧接着第二个请求(也是本实例)发现已被接管(非 OTHER_OWNER, 且未过期) → PROCESSING
        // 用一个新实例模拟并发: 直接把 expire 拉长再请求
        physicalDelete("UPDATE wms_idempotent_log SET processing_expire_at = DATE_ADD(NOW(), INTERVAL 60 SECOND) "
            + "WHERE idempotent_key = '" + key + "'");
        AcquireResult r = idempotentService.tryAcquire(key, "BIZ-4", "PREEMPT");
        assertEquals(AcquireResult.PROCESSING, r.getState(),
            "已被他人接管且未过期时, 本次应返回 PROCESSING 而非 TAKEOVER");
    }
}

package org.dromara.wms.job;

import org.dromara.wms.domain.WmsIdempotentLog;
import org.dromara.wms.mapper.WmsIdempotentLogMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 幂等孤儿清理 Job 测试
 *
 * @author wms-ai
 */
class IdempotentCleanupJobTest extends WmsJobTestBase {

    private static final String MARKER = "JOB-IDEM-";
    private IdempotentCleanupJob job;
    private WmsIdempotentLogMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = mapper(WmsIdempotentLogMapper.class);
        job = new IdempotentCleanupJob(mapper);
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @AfterEach
    void tearDown() {
        physicalDelete("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE '" + MARKER + "%'");
    }

    @Test
    void marks_expired_processing_as_fail() {
        String key = MARKER + "expired";
        seedProcessing(key, new Date(System.currentTimeMillis() - 120_000L)); // 过期+超宽限

        job.run();

        WmsIdempotentLog row = mapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsIdempotentLog>()
                .eq(WmsIdempotentLog::getIdempotentKey, key));
        assertEquals(3, row.getProcessStatus(), "超时 PROCESSING 应被标记 FAIL(3)");
        assertEquals("TIMEOUT", row.getResultCode());
    }

    @Test
    void skips_recent_processing() {
        String key = MARKER + "recent";
        seedProcessing(key, new Date(System.currentTimeMillis() + 60_000L)); // 未过期

        job.run();

        WmsIdempotentLog row = mapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsIdempotentLog>()
                .eq(WmsIdempotentLog::getIdempotentKey, key));
        assertEquals(1, row.getProcessStatus(), "未过期 PROCESSING 不应被清理");
    }

    private void seedProcessing(String key, Date expireAt) {
        WmsIdempotentLog log = new WmsIdempotentLog();
        log.setIdempotentKey(key);
        log.setBizNo(MARKER + "B");
        log.setBizType("PREEMPT");
        log.setProcessStatus(1); // PROCESSING
        log.setProcessingExpireAt(expireAt);
        log.setOwnerInstance("test-instance");
        log.setHeartbeatAt(new Date());
        mapper.insert(log);
    }
}

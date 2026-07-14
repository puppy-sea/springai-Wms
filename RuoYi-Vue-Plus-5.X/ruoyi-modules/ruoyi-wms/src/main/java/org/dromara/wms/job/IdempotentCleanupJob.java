package org.dromara.wms.job;

import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsIdempotentLog;
import org.dromara.wms.mapper.WmsIdempotentLogMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * 幂等孤儿清理 Job (R2 兜底): 扫超时 PROCESSING 标记 FAIL, 防无限卡死。
 * <p>
 * 宽限期: processing_expire_at 过期后再等 60s (确保真失联, 不误杀在途接管)。
 * H1 的 tryAcquire 已能接管超时记录; 本 Job 是双保险 + 可观测。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class IdempotentCleanupJob {

    private static final int BATCH = 500;
    private static final long GRACE_SEC = 60L;

    private final WmsIdempotentLogMapper idempotentLogMapper;

    public IdempotentCleanupJob(WmsIdempotentLogMapper idempotentLogMapper) {
        this.idempotentLogMapper = idempotentLogMapper;
    }

    /**
     * 每 30 秒扫一次超时 PROCESSING (初始延迟 120s)
     */
    @Scheduled(fixedDelay = 30_000L, initialDelay = 120_000L)
    public void run() {
        Date expireBefore = new Date(System.currentTimeMillis() - GRACE_SEC * 1000L);
        List<WmsIdempotentLog> stuck = idempotentLogMapper.selectExpiredProcessing(expireBefore, BATCH);
        if (stuck.isEmpty()) {
            return;
        }
        int n = 0;
        for (WmsIdempotentLog log : stuck) {
            int affected = idempotentLogMapper.casMarkTimeoutFail(log.getIdempotentKey());
            if (affected == 1) {
                n++;
            }
        }
        log.info("idempotent cleanup job done, kv {} {}", LogKv.kv("scanned", stuck.size()), LogKv.kv("markedFail", n));
    }
}

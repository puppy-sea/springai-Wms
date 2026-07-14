package org.dromara.wms.job;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.InventoryKeys;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsInventoryCompensate;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.mapper.WmsInventoryCompensateMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.dromara.wms.redis.InventoryLuaExecutor;
import org.dromara.wms.redis.dto.ReserveItem;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * R1 补偿 Job: 处理 RELEASE_REVERT_PENDING 事件, 重试 Lua 回加 available。
 * <p>
 * A1 修复: release.lua 已幂等化(SETNX reverted 标记), 故补偿重试不会超加;
 *   不再"Lua 失败回退 revert_applied=0"——Lua 幂等使重试天然安全。
 * B3 修复: 事件 claim (status 0->2 processing CAS) + run 开头重置卡死 status=2->0。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class CompensateJob {

    private static final int BATCH = 200;
    private static final long BACKOFF_SEC = 10L;
    private static final int ST_PENDING = 0;
    private static final int ST_PROCESSING = 2;
    private static final int ST_SUCCESS = 1;
    private static final int ST_DEAD = 3;

    private final WmsInventoryCompensateMapper compensateMapper;
    private final WmsStockReservationMapper reservationMapper;
    private final InventoryLuaExecutor luaExecutor;

    public CompensateJob(WmsInventoryCompensateMapper compensateMapper,
                         WmsStockReservationMapper reservationMapper,
                         InventoryLuaExecutor luaExecutor) {
        this.compensateMapper = compensateMapper;
        this.reservationMapper = reservationMapper;
        this.luaExecutor = luaExecutor;
    }

    @Scheduled(fixedDelay = 10_000L, initialDelay = 30_000L)
    public void run() {
        // B3: 重置卡死 processing (实例崩溃后 status=2 残留) -> 回 0 待重试
        compensateMapper.update(null, new LambdaUpdateWrapper<WmsInventoryCompensate>()
            .eq(WmsInventoryCompensate::getCompensateStatus, ST_PROCESSING)
            .lt(WmsInventoryCompensate::getNextRetryAt, new Date())
            .set(WmsInventoryCompensate::getCompensateStatus, ST_PENDING));

        List<WmsInventoryCompensate> events = compensateMapper.selectList(
            new LambdaQueryWrapper<WmsInventoryCompensate>()
                .eq(WmsInventoryCompensate::getEventType, "RELEASE_REVERT_PENDING")
                .eq(WmsInventoryCompensate::getCompensateStatus, ST_PENDING)
                .last("LIMIT " + BATCH));
        if (events.isEmpty()) {
            return;
        }
        int ok = 0, skip = 0, fail = 0;
        for (WmsInventoryCompensate ev : events) {
            try {
                String r = process(ev);
                if ("OK".equals(r)) ok++;
                else if ("SKIP".equals(r)) skip++;
                else fail++;
            } catch (Exception ex) {
                fail++;
                log.error("compensate event unexpected error, kv {} err {}",
                    LogKv.kv("eventId", ev.getEventId()), ex.getMessage());
            }
        }
        log.info("compensate job done, kv {} {} {}", LogKv.kv("ok", ok), LogKv.kv("skip", skip), LogKv.kv("fail", fail));
    }

    String process(WmsInventoryCompensate ev) {
        // B3: claim 事件 status 0->2 + 设租约 next_retry_at (崩溃后 stuck reset 能命中)
        Date lease = new Date(System.currentTimeMillis() + BACKOFF_SEC * 1000L);
        int claimed = compensateMapper.update(null, new LambdaUpdateWrapper<WmsInventoryCompensate>()
            .eq(WmsInventoryCompensate::getId, ev.getId())
            .eq(WmsInventoryCompensate::getCompensateStatus, ST_PENDING)
            .set(WmsInventoryCompensate::getCompensateStatus, ST_PROCESSING)
            .set(WmsInventoryCompensate::getNextRetryAt, lease));
        if (claimed == 0) {
            return "SKIP"; // 已被他人 claim 或已完成
        }
        Long resId = ev.getReservationId();
        if (resId == null) {
            markStatus(ev, ST_DEAD, "no reservation_id");
            return "FAIL";
        }
        WmsStockReservation res = reservationMapper.selectById(resId);
        if (res == null) {
            markStatus(ev, ST_DEAD, "reservation not found " + resId);
            return "FAIL";
        }
        if (Integer.valueOf(1).equals(res.getRevertApplied())) {
            markStatus(ev, ST_SUCCESS, null); // 已回加, 收口
            return "SKIP";
        }
        // A1: 调幂等 Lua 回加 (SETNX 保证不超加, 即使"超时但实际成功"重试也安全)
        try {
            List<ReserveItem> items = JSONUtil.toList(ev.getPayload(), ReserveItem.class);
            InventoryKeys.Canonical c = InventoryKeys.build(items);
            luaExecutor.executeRelease(c.keys(), String.valueOf(ev.getOrderId()), c.itemsJson());
            // 成功 (含 alreadyReverted 命中) -> revert_applied=1 + 事件完成
            reservationMapper.update(null, new LambdaUpdateWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getId, resId)
                .set(WmsStockReservation::getRevertApplied, 1));
            markStatus(ev, ST_SUCCESS, null);
            return "OK";
        } catch (Exception luaEx) {
            // Lua 真失败(脚本错误/Redis 不可达): 幂等 Lua 保证重试安全, 不回退 revert_applied
            int retry = (ev.getRetryCount() == null ? 0 : ev.getRetryCount()) + 1;
            int maxRetry = ev.getMaxRetry() == null ? 5 : ev.getMaxRetry();
            if (retry >= maxRetry) {
                markStatusWithRetry(ev, ST_DEAD, retry, StrUtil.maxLength(luaEx.getMessage(), 480));
                log.error("compensate dead letter, kv {} {}", LogKv.kv("eventId", ev.getEventId()), LogKv.kv("retry", retry));
            } else {
                markStatusWithRetry(ev, ST_PENDING, retry, StrUtil.maxLength(luaEx.getMessage(), 480));
            }
            return "FAIL";
        }
    }

    private void markStatus(WmsInventoryCompensate ev, int status, String lastError) {
        compensateMapper.update(null, new LambdaUpdateWrapper<WmsInventoryCompensate>()
            .eq(WmsInventoryCompensate::getId, ev.getId())
            .set(WmsInventoryCompensate::getCompensateStatus, status)
            .set(lastError != null, WmsInventoryCompensate::getLastError, lastError));
    }

    private void markStatusWithRetry(WmsInventoryCompensate ev, int status, int retry, String lastError) {
        Date nextRetry = status == ST_PENDING ? new Date(System.currentTimeMillis() + BACKOFF_SEC * 1000L) : null;
        compensateMapper.update(null, new LambdaUpdateWrapper<WmsInventoryCompensate>()
            .eq(WmsInventoryCompensate::getId, ev.getId())
            .set(WmsInventoryCompensate::getCompensateStatus, status)
            .set(WmsInventoryCompensate::getRetryCount, retry)
            .set(WmsInventoryCompensate::getNextRetryAt, nextRetry)
            .set(WmsInventoryCompensate::getLastError, lastError));
    }
}

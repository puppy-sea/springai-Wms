package org.dromara.wms.job;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.domain.bo.ReleaseRequest;
import org.dromara.wms.mapper.WmsOutboundOrderMapper;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.dromara.wms.service.InventoryReservationService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * TTL 释放 Job (S10 扫表兜底): 扫 PENDING 且过期的预占, 调 release 释放。
 * <p>
 * A5: 调 release 前先 SELECT order 状态, 非 2(预占成功) 跳过, 不进 tryAcquire, 避免污染幂等表。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class TtlReleaseJob {

    private static final int BATCH = 200;

    private final WmsStockReservationMapper reservationMapper;
    private final WmsOutboundOrderMapper orderMapper;
    private final InventoryReservationService reservationService;

    public TtlReleaseJob(WmsStockReservationMapper reservationMapper,
                         WmsOutboundOrderMapper orderMapper,
                         InventoryReservationService reservationService) {
        this.reservationMapper = reservationMapper;
        this.orderMapper = orderMapper;
        this.reservationService = reservationService;
    }

    /**
     * 每 15 秒扫一次过期 PENDING (初始延迟 60s)
     */
    @Scheduled(fixedDelay = 15_000L, initialDelay = 60_000L)
    public void run() {
        List<WmsStockReservation> expired = reservationMapper.selectPendingExpired(new Date(), BATCH);
        if (expired.isEmpty()) {
            return;
        }
        // 按 orderId 去重 (一单 N 行 reservation, 一次 release 释放全部)
        Set<Long> orderIds = new LinkedHashSet<>();
        for (WmsStockReservation r : expired) {
            if (r.getOrderId() != null) {
                orderIds.add(r.getOrderId());
            }
        }
        String cycle = "TTL-" + System.currentTimeMillis();
        int released = 0, skipped = 0;
        for (Long orderId : orderIds) {
            try {
                // A5: 先轻量预判订单状态, 已确认/已释放的不进 tryAcquire, 避免污染幂等表
                WmsOutboundOrder o = orderMapper.selectById(orderId);
                if (o == null || o.getOrderStatus() == null || o.getOrderStatus() != 2) {
                    skipped++;
                    continue;
                }
                ReleaseRequest req = new ReleaseRequest();
                req.setOrderId(orderId);
                req.setBusinessNo(cycle);
                req.setReason("TIMEOUT");
                reservationService.release(req);
                released++;
            } catch (ServiceException e) {
                int code = e.getCode() == null ? 0 : e.getCode();
                if (code == 40005 || code == 40006) {
                    skipped++;
                } else {
                    log.warn("ttl release unexpected, kv {} {} {}",
                        LogKv.kv("orderId", orderId), LogKv.kv("code", code), LogKv.kv("msg", e.getMessage()));
                    skipped++;
                }
            } catch (Exception ex) {
                log.error("ttl release error, kv {} err {}", LogKv.kv("orderId", orderId), ex.getMessage());
            }
        }
        log.info("ttl release job done, kv {} {}", LogKv.kv("released", released), LogKv.kv("skipped", skipped));
    }
}

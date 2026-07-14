package org.dromara.wms.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.lock.LockInfo;
import com.baomidou.lock.LockTemplate;
import com.baomidou.lock.executor.RedissonLockExecutor;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.*;
import org.dromara.wms.mapper.*;
import org.dromara.wms.service.WmsDiffOrderService;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Date;

/**
 * R6 确认后缺货差异单流转
 * <p>
 * C2-fix: restock Redis 在 @Transactional 外 (用 TransactionTemplate 包 DB, bucket.set 在事务后)
 * H1-fix: force/reconcile 多桶校验
 * H3-fix: readCurrentAvailable 完整维度
 * H4-fix: reportShortPick 加 Lock4j 防并发双建
 * 绝不调 release.lua (防二次释放)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WmsDiffOrderServiceImpl implements WmsDiffOrderService {
    private final WmsDiffOrderMapper diffOrderMapper;
    private final WmsStockReservationMapper reservationMapper;
    private final WmsInventoryFlowMapper flowMapper;
    private final WmsInventoryMapper inventoryMapper;
    private final RedissonClient redissonClient;
    private final TransactionTemplate transactionTemplate;
    private final LockTemplate lockTemplate;

    @Override
    public WmsDiffOrder reportShortPick(Long reservationId, Integer shortageQty, String diffType) {
        // H4-fix: 边界校验
        if (shortageQty == null || shortageQty <= 0) throw new ServiceException("短缺数量必须为正");
        WmsStockReservation res = reservationMapper.selectById(reservationId);
        if (res == null) throw new ServiceException("预占单不存在: " + reservationId);
        if (!Integer.valueOf(3).equals(res.getReservationStatus()))
            throw new ServiceException("预占单未确认, 不能上报缺货");
        if (shortageQty > res.getReservedQty())
            throw new ServiceException("短缺数量(" + shortageQty + ")超过预占数量(" + res.getReservedQty() + ")");

        // H4-fix: Lock4j 串行化同 reservationId 的 check+insert (防并发双建)
        LockInfo lock = lockTemplate.lock("diff:" + reservationId, 30000L, 3000L, RedissonLockExecutor.class);
        if (lock == null) throw new ServiceException("差异单创建中, 请稍后重试");
        try {
            Long openCount = diffOrderMapper.selectCount(
                new LambdaQueryWrapper<WmsDiffOrder>()
                    .eq(WmsDiffOrder::getReservationId, reservationId)
                    .in(WmsDiffOrder::getDiffStatus, 0, 1, 2));
            if (openCount != null && openCount > 0)
                throw new ServiceException("该预占单已有未处理的差异单");

            WmsDiffOrder diff = new WmsDiffOrder();
            diff.setDiffNo("DF" + IdUtil.getSnowflakeNextIdStr());
            diff.setReservationId(reservationId);
            diff.setOrderId(res.getOrderId());
            diff.setOrderItemId(res.getOrderItemId());
            diff.setWarehouseId(res.getWarehouseId());
            diff.setOwnerId(res.getOwnerId());
            diff.setProductId(res.getProductId());
            diff.setSkuId(res.getSkuId());
            diff.setGoodsStatus(res.getGoodsStatus());
            diff.setShortageQty(shortageQty);
            diff.setDiffType(diffType);
            diff.setDiffStatus(0);
            diff.setHandleBy(0L);
            diffOrderMapper.insert(diff);
            log.info("diff order created, kv {} {}", LogKv.kv("diffNo", diff.getDiffNo()), LogKv.kv("traceId", MDC.get("traceId")));
            return diff;
        } finally {
            lockTemplate.releaseLock(lock);
        }
    }

    @Override
    public void processLoss(Long diffId) {
        WmsDiffOrder diff = diffOrderMapper.selectById(diffId);
        if (diff == null) throw new ServiceException("差异单不存在");
        // DB 操作用 TransactionTemplate (C2-fix: 不含 Redis)
        transactionTemplate.executeWithoutResult(status -> {
            int affected = diffOrderMapper.update(null, new LambdaUpdateWrapper<WmsDiffOrder>()
                .eq(WmsDiffOrder::getId, diffId).eq(WmsDiffOrder::getDiffStatus, 0)
                .set(WmsDiffOrder::getDiffStatus, 1).set(WmsDiffOrder::getDiffType, "LOSS"));
            if (affected == 0) throw new ServiceException("差异单状态已变");
            int curAvail = readCurrentAvailable(diff);
            WmsInventoryFlow flow = buildFlow(diff, "ADJUST", "DECREASE", -diff.getShortageQty(), curAvail, curAvail);
            flow.setRemark("R6 loss: 盘亏 " + diff.getShortageQty());
            flowMapper.insert(flow);
            int affected2 = diffOrderMapper.update(null, new LambdaUpdateWrapper<WmsDiffOrder>()
                .eq(WmsDiffOrder::getId, diffId).eq(WmsDiffOrder::getDiffStatus, 1)
                .set(WmsDiffOrder::getDiffStatus, 3).set(WmsDiffOrder::getReverseFlowId, flow.getId())
                .set(WmsDiffOrder::getHandleTime, new Date()));
            if (affected2 == 0) throw new ServiceException("差异单状态已变(并发)");
        });
        log.info("diff loss done, kv {}", LogKv.kv("diffId", diffId));
    }

    @Override
    public void processRestock(Long diffId) {
        WmsDiffOrder diff = diffOrderMapper.selectById(diffId);
        if (diff == null) throw new ServiceException("差异单不存在");

        // C2-fix: 先读 Redis 当前值 (事务外)
        String redisKey = "stock:sku:" + diff.getSkuId();
        RBucket<String> bucket = redissonClient.getBucket(redisKey, StringCodec.INSTANCE);
        String raw = bucket.get();
        int before = (raw == null) ? 0 : Integer.parseInt(raw);
        int after = before + diff.getShortageQty();

        // C2-fix: DB 操作用 TransactionTemplate (不含 Redis)
        transactionTemplate.executeWithoutResult(status -> {
            int affected = diffOrderMapper.update(null, new LambdaUpdateWrapper<WmsDiffOrder>()
                .eq(WmsDiffOrder::getId, diffId).eq(WmsDiffOrder::getDiffStatus, 0)
                .set(WmsDiffOrder::getDiffStatus, 2).set(WmsDiffOrder::getDiffType, "RESTOCK"));
            if (affected == 0) throw new ServiceException("差异单状态已变");

            WmsInventoryFlow flow = buildFlow(diff, "ADJUST", "INCREASE", diff.getShortageQty(), before, after);
            flow.setRemark("R6 restock: 补货 " + diff.getShortageQty());
            flowMapper.insert(flow);

            WmsInventory inv = inventoryMapper.selectOne(
                new LambdaQueryWrapper<WmsInventory>()
                    .eq(WmsInventory::getSkuId, diff.getSkuId())
                    .eq(WmsInventory::getWarehouseId, diff.getWarehouseId())
                    .eq(WmsInventory::getOwnerId, diff.getOwnerId())
                    .eq(WmsInventory::getGoodsStatus, diff.getGoodsStatus())
                    .last("LIMIT 1"));
            if (inv != null) {
                inventoryMapper.update(null, new LambdaUpdateWrapper<WmsInventory>()
                    .eq(WmsInventory::getId, inv.getId())
                    .eq(WmsInventory::getVersion, inv.getVersion())
                    .set(WmsInventory::getAvailableQty, after)
                    .set(WmsInventory::getVersion, inv.getVersion() + 1));
            }

            int affected2 = diffOrderMapper.update(null, new LambdaUpdateWrapper<WmsDiffOrder>()
                .eq(WmsDiffOrder::getId, diffId).eq(WmsDiffOrder::getDiffStatus, 2)
                .set(WmsDiffOrder::getDiffStatus, 4).set(WmsDiffOrder::getRestockFlowId, flow.getId())
                .set(WmsDiffOrder::getHandleTime, new Date()));
            if (affected2 == 0) throw new ServiceException("差异单状态已变(并发)");
        });

        // C2-fix: Redis 在事务外 (DB 已提交后才改 Redis; 失败则 under-count, 对账告警, 管理员可 force-reconcile)
        try {
            bucket.set(String.valueOf(after));
            log.info("diff restock done, kv {} redisBefore={} redisAfter={}", LogKv.kv("diffId", diffId), before, after);
        } catch (Exception e) {
            log.error("diff restock Redis set FAIL (DB committed, Redis stale, use force-reconcile to fix), kv {} err {}",
                LogKv.kv("diffId", diffId), e.getMessage());
            throw new ServiceException("补货 DB 已完成, Redis 同步失败, 请用 force-reconcile 修正");
        }
    }

    private WmsInventoryFlow buildFlow(WmsDiffOrder diff, String bizType, String opType, int changeQty, int beforeAvail, int afterAvail) {
        WmsInventoryFlow f = new WmsInventoryFlow();
        f.setFlowNo("F" + IdUtil.getSnowflakeNextIdStr());
        f.setBizNo(diff.getDiffNo());
        f.setBizType(bizType);
        f.setOperationType(opType);
        f.setWarehouseId(diff.getWarehouseId());
        f.setOwnerId(diff.getOwnerId());
        f.setProductId(diff.getProductId());
        f.setSkuId(diff.getSkuId());
        f.setGoodsStatus(diff.getGoodsStatus());
        f.setChangeQty(changeQty);
        f.setBeforeAvailableQty(beforeAvail);
        f.setAfterAvailableQty(afterAvail);
        f.setBeforeTotalQty(0);
        f.setAfterTotalQty(0);
        return f;
    }

    /** H3-fix: 按完整维度查 */
    private int readCurrentAvailable(WmsDiffOrder diff) {
        WmsInventory inv = inventoryMapper.selectOne(
            new LambdaQueryWrapper<WmsInventory>()
                .eq(WmsInventory::getSkuId, diff.getSkuId())
                .eq(WmsInventory::getWarehouseId, diff.getWarehouseId())
                .eq(WmsInventory::getOwnerId, diff.getOwnerId())
                .eq(WmsInventory::getGoodsStatus, diff.getGoodsStatus())
                .last("LIMIT 1"));
        return inv == null ? 0 : (inv.getAvailableQty() == null ? 0 : inv.getAvailableQty());
    }
}

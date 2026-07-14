package org.dromara.wms.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.lock.LockInfo;
import com.baomidou.lock.LockTemplate;
import com.baomidou.lock.executor.RedissonLockExecutor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.exception.ReservationErrorCode;
import org.dromara.wms.common.exception.WmsExceptions;
import org.dromara.wms.common.utils.InventoryKeys;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsInventoryCompensate;
import org.dromara.wms.domain.WmsInventoryFlow;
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
import org.dromara.wms.redis.dto.ReserveItem;
import org.dromara.wms.redis.dto.ReserveLuaResult;
import org.dromara.wms.service.IdempotentService;
import org.dromara.wms.service.InventoryReservationService;
import org.dromara.wms.service.dto.AcquireResult;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 库存预占核心交易服务实现
 * <p>
 * 详见 T0-2 模块1 v2.0 设计 §2/§3。
 * 不变量: Lua 在 DB 事务外; CAS 副作用后置; confirm 不动 available;
 * 幂等键 orderId:operationType:businessNo; flow 单向追加; 热路径不 UPDATE wms_inventory。
 *
 * @author wms-ai
 */
@Slf4j
@Service
public class InventoryReservationServiceImpl implements InventoryReservationService {

    private static final String OP_PREEMPT = "PREEMPT";
    private static final String OP_CONFIRM = "CONFIRM";
    private static final String OP_RELEASE = "RELEASE";

    /** order_status: 0新建 1预占中 2预占成功 3拣货中 4已出库 5失败 6已取消 */
    private static final int ORDER_NEW = 0;
    private static final int ORDER_PREEMPT_OK = 2;
    private static final int ORDER_PICKING = 3;
    private static final int ORDER_CANCELLED = 6;
    /** reservation_status: 0初始化 1预占成功 2预占失败 3已确认扣减 4已释放 */
    private static final int RS_PENDING = 1;
    private static final int RS_CONFIRMED = 3;
    private static final int RS_RELEASED = 4;

    private static final long DEFAULT_EXPIRE_SEC = 1800L;
    private static final long REVERT_SLA_SEC = 60L;

    private final IdempotentService idempotentService;
    private final InventoryLuaExecutor luaExecutor;
    private final LockTemplate lockTemplate;
    private final TransactionTemplate transactionTemplate;

    private final WmsStockReservationMapper reservationMapper;
    private final WmsOutboundOrderMapper orderMapper;
    private final WmsOutboundOrderItemMapper itemMapper;
    private final WmsInventoryFlowMapper flowMapper;
    private final WmsInventoryCompensateMapper compensateMapper;

    public InventoryReservationServiceImpl(IdempotentService idempotentService,
                                           InventoryLuaExecutor luaExecutor,
                                           LockTemplate lockTemplate,
                                           PlatformTransactionManager txManager,
                                           WmsStockReservationMapper reservationMapper,
                                           WmsOutboundOrderMapper orderMapper,
                                           WmsOutboundOrderItemMapper itemMapper,
                                           WmsInventoryFlowMapper flowMapper,
                                           WmsInventoryCompensateMapper compensateMapper) {
        this.idempotentService = idempotentService;
        this.luaExecutor = luaExecutor;
        this.lockTemplate = lockTemplate;
        this.transactionTemplate = new TransactionTemplate(txManager);
        this.reservationMapper = reservationMapper;
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.flowMapper = flowMapper;
        this.compensateMapper = compensateMapper;
    }

    // ============================ reserve ============================

    @Override
    public ReserveResult reserve(ReserveRequest req) {
        String idempotentKey = buildKey(req.getOrderId(), OP_PREEMPT, req.getBusinessNo());
        // R3: 聚合同 sku + 按 skuId 排序生成 canonical 序
        List<ReserveItem> luaItems = aggregateBySku(req.getLines());
        InventoryKeys.Canonical canonical = InventoryKeys.build(luaItems);

        AcquireResult acquire = idempotentService.tryAcquire(idempotentKey, req.getOrderNo(), OP_PREEMPT);
        if (AcquireResult.EXISTING.equals(acquire.getState())) {
            return replayReserve(acquire);
        }
        if (!acquire.shouldRunBusiness()) {
            throw WmsExceptions.raise(ReservationErrorCode.PROCESSING_IN_PROGRESS);
        }

        LockInfo lock = lockTemplate.lock("reservation:" + req.getOrderId(), 30000L, 3000L, RedissonLockExecutor.class);
        if (lock == null) {
            idempotentService.markFail(idempotentKey, ReservationErrorCode.LOCK_TIMEOUT.name(), "lock timeout");
            throw WmsExceptions.raise(ReservationErrorCode.LOCK_TIMEOUT);
        }
        try {
            // 双检幂等
            if (isAlreadyDone(idempotentKey)) {
                return replayReserveLog(idempotentService.load(idempotentKey));
            }
            // A3 fencing: 续期 + 校验仍持有, 防接管后旧实例继续扣减双扣
            idempotentService.heartbeat(idempotentKey);
            if (!idempotentService.verifyOwnership(idempotentKey)) {
                idempotentService.markFail(idempotentKey, "TAKEOVER", "ownership lost before lua");
                throw WmsExceptions.raise(ReservationErrorCode.PROCESSING_IN_PROGRESS);
            }
            // Lua 扣减 (DB 事务外; A3 硬 fencing: ownerToken 进 Lua 原子校验, 消除 verifyOwnership 与 DECRBY 间 TOCTOU)
            long expireAtSec = (System.currentTimeMillis() + (req.getExpireSeconds() == null ? DEFAULT_EXPIRE_SEC : req.getExpireSeconds()) * 1000L) / 1000L;
            ReserveLuaResult lua = luaExecutor.executeReserve(
                canonical.keys(), String.valueOf(req.getOrderId()), idempotentKey, expireAtSec, canonical.itemsJson(),
                idempotentService.getOwnerInstance());
            // Lua 成功(不足/错配已在 executor 内抛出)

            // v3: DB 落库前再 heartbeat(续 owner key TTL, 防长 DB 操作导致 fencing key 过期)
            idempotentService.heartbeat(idempotentKey);
            try {
                transactionTemplate.executeWithoutResult(status -> persistReserve(req, canonical, lua, idempotentKey, expireAtSec));
            } catch (RuntimeException dbEx) {
                // DB 落库失败: Redis 已扣不可逆, best-effort 回加
                log.error("reserve DB fail, revert redis, kv {} err {}",
                    LogKv.kv("orderId", req.getOrderId()), dbEx.getMessage());
                safeRevertRedis(canonical.keys(), String.valueOf(req.getOrderId()), canonical.itemsJson(), idempotentKey, dbEx);
                idempotentService.markFail(idempotentKey, "DB_FAIL", dbEx.getMessage());
                throw new ServiceException("预占落库失败: " + dbEx.getMessage());
            }

            ReserveResult result = buildReserveResult(req, lua);
            idempotentService.markSuccess(idempotentKey, "OK", JSONUtil.toJsonStr(result), canonical.itemsJson());
            log.info("reserve ok, kv {} {}", LogKv.kv("orderId", req.getOrderId()), LogKv.kv("traceId", MDC.get("traceId")));
            return result;
        } finally {
            lockTemplate.releaseLock(lock);
        }
    }

    private void persistReserve(ReserveRequest req, InventoryKeys.Canonical canonical, ReserveLuaResult lua,
                                String idempotentKey, long expireAtSec) {
        WmsOutboundOrder order = orderMapper.selectById(req.getOrderId());
        if (order == null) {
            throw WmsExceptions.raise(ReservationErrorCode.RESERVATION_NOT_FOUND, "order not found " + req.getOrderId());
        }
        // sku -> lua before/after
        Map<String, ReserveLuaResult.Item> luaBySku = lua.getItems().stream()
            .collect(Collectors.toMap(ReserveLuaResult.Item::getSkuId, i -> i, (a, b) -> a));
        Date now = new Date();
        Date expireTime = new Date(expireAtSec * 1000L);
        List<String> reservationNos = new ArrayList<>();
        for (ReserveLine line : req.getLines()) {
            String rNo = "RN" + IdUtil.getSnowflakeNextIdStr();
            reservationNos.add(rNo);
            WmsStockReservation r = new WmsStockReservation();
            r.setReservationNo(rNo);
            r.setBizNo(req.getBusinessNo());
            r.setOrderId(req.getOrderId());
            r.setOrderNo(req.getOrderNo());
            r.setOrderItemId(line.getOrderItemId());
            r.setWarehouseId(req.getWarehouseId());
            r.setOwnerId(req.getOwnerId());
            r.setProductId(line.getProductId());
            r.setSkuId(line.getSkuId());
            r.setCategoryId(line.getCategoryId());
            r.setGoodsStatus(line.getGoodsStatus());
            r.setRequestQty(line.getQty());
            r.setReservedQty(line.getQty());
            r.setReservationStatus(RS_PENDING);
            r.setVersion(0);
            r.setIdempotentKey(idempotentKey);
            r.setExpireTime(expireTime);
            r.setLastOp(OP_PREEMPT);
            r.setRevertApplied(0);
            reservationMapper.insert(r);

            // flow: available before/after 取 Lua; total/locked 维度由对账 Job(H3) 同步, 此处置 0
            ReserveLuaResult.Item delta = luaBySku.get(String.valueOf(line.getSkuId()));
            flowMapper.insert(buildFlow(req, line, "OUTBOUND", "LOCK", delta, now));
        }
        // CAS order 0 -> 2
        int orderAffected = orderMapper.casUpdateOrderStatus(req.getOrderId(), ORDER_NEW, ORDER_PREEMPT_OK, order.getVersion());
        if (orderAffected == 0) {
            throw WmsExceptions.raise(ReservationErrorCode.CAS_CONFLICT, "order status not NEW " + req.getOrderId());
        }
        // CAS items 0 -> 2
        for (ReserveLine line : req.getLines()) {
            int itemAffected = itemMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WmsOutboundOrderItem>()
                    .eq(WmsOutboundOrderItem::getId, line.getOrderItemId())
                    .eq(WmsOutboundOrderItem::getItemStatus, 0)
                    .set(WmsOutboundOrderItem::getItemStatus, 2)
                    .set(WmsOutboundOrderItem::getReservedQty, line.getQty()));
            if (itemAffected == 0) {
                throw WmsExceptions.raise(ReservationErrorCode.CAS_CONFLICT, "item not NEW " + line.getOrderItemId());
            }
        }
    }

    // ============================ confirm ============================

    @Override
    public ConfirmResult confirm(ConfirmRequest req) {
        String idempotentKey = buildKey(req.getOrderId(), OP_CONFIRM, req.getBusinessNo());
        AcquireResult acquire = idempotentService.tryAcquire(idempotentKey, String.valueOf(req.getOrderId()), OP_CONFIRM);
        if (AcquireResult.EXISTING.equals(acquire.getState())) {
            return replayConfirm(acquire);
        }
        if (!acquire.shouldRunBusiness()) {
            throw WmsExceptions.raise(ReservationErrorCode.PROCESSING_IN_PROGRESS);
        }

        LockInfo lock = lockTemplate.lock("reservation:" + req.getOrderId(), 30000L, 3000L, RedissonLockExecutor.class);
        if (lock == null) {
            idempotentService.markFail(idempotentKey, ReservationErrorCode.LOCK_TIMEOUT.name(), "lock timeout");
            throw WmsExceptions.raise(ReservationErrorCode.LOCK_TIMEOUT);
        }
        try {
            if (isAlreadyDone(idempotentKey)) {
                return replayConfirmLog(idempotentService.load(idempotentKey));
            }
            WmsOutboundOrder order = orderMapper.selectById(req.getOrderId());
            if (order == null) {
                throw WmsExceptions.raise(ReservationErrorCode.RESERVATION_NOT_FOUND);
            }
            // 订单级 CAS 2 -> 3
            int affected = orderMapper.casUpdateOrderStatus(req.getOrderId(), ORDER_PREEMPT_OK, ORDER_PICKING, order.getVersion());
            if (affected == 0) {
                throw diagnoseOrderConflict(req.getOrderId(), true);
            }
            // 批量 reservation 1 -> 3
            List<WmsStockReservation> reservations = listPendingReservations(req.getOrderId());
            // A2: 读当前 Redis available (confirm 不动 available, before=after=当前值)
            Map<Long, Integer> availBySku = readAvailBySku(reservations);
            List<Long> confirmedIds = new ArrayList<>();
            Date now = new Date();
            for (WmsStockReservation r : reservations) {
                int ra = reservationMapper.casUpdateStatus(r.getId(), RS_PENDING, RS_CONFIRMED, r.getVersion(), OP_CONFIRM, now, null);
                if (ra == 0) {
                    throw WmsExceptions.raise(ReservationErrorCode.CAS_CONFLICT, "reservation not PENDING " + r.getId());
                }
                confirmedIds.add(r.getId());
                flowMapper.insert(buildConfirmFlow(r, availBySku.getOrDefault(r.getSkuId(), 0)));
            }
            ConfirmResult result = new ConfirmResult();
            result.setOrderId(req.getOrderId());
            result.setConfirmedReservationIds(confirmedIds);
            idempotentService.markSuccess(idempotentKey, "OK", JSONUtil.toJsonStr(result), null);
            log.info("confirm ok, kv {} {}", LogKv.kv("orderId", req.getOrderId()), LogKv.kv("traceId", MDC.get("traceId")));
            return result;
        } finally {
            lockTemplate.releaseLock(lock);
        }
    }

    // ============================ release ============================

    @Override
    public ReleaseResult release(ReleaseRequest req) {
        String idempotentKey = buildKey(req.getOrderId(), OP_RELEASE, req.getBusinessNo());
        AcquireResult acquire = idempotentService.tryAcquire(idempotentKey, String.valueOf(req.getOrderId()), OP_RELEASE);
        if (AcquireResult.EXISTING.equals(acquire.getState())) {
            return replayRelease(acquire);
        }
        if (!acquire.shouldRunBusiness()) {
            throw WmsExceptions.raise(ReservationErrorCode.PROCESSING_IN_PROGRESS);
        }

        LockInfo lock = lockTemplate.lock("reservation:" + req.getOrderId(), 30000L, 3000L, RedissonLockExecutor.class);
        if (lock == null) {
            idempotentService.markFail(idempotentKey, ReservationErrorCode.LOCK_TIMEOUT.name(), "lock timeout");
            throw WmsExceptions.raise(ReservationErrorCode.LOCK_TIMEOUT);
        }
        try {
            if (isAlreadyDone(idempotentKey)) {
                return replayReleaseLog(idempotentService.load(idempotentKey));
            }
            WmsOutboundOrder order = orderMapper.selectById(req.getOrderId());
            if (order == null) {
                throw WmsExceptions.raise(ReservationErrorCode.RESERVATION_NOT_FOUND);
            }
            // 订单级 CAS 2 -> 6
            int affected = orderMapper.casUpdateOrderStatus(req.getOrderId(), ORDER_PREEMPT_OK, ORDER_CANCELLED, order.getVersion());
            if (affected == 0) {
                // A4: 已释放(status=6) -> 先查 reservations 诚实判定, 全 RELEASED 才幂等收口, 不一致抛 UNKNOWN
                WmsOutboundOrder latest = orderMapper.selectById(req.getOrderId());
                Integer s = latest == null ? null : latest.getOrderStatus();
                if (s != null && s == ORDER_CANCELLED) {
                    List<WmsStockReservation> relRes = reservationMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsStockReservation>()
                            .eq(WmsStockReservation::getOrderId, req.getOrderId()));
                    boolean allReleased = !relRes.isEmpty();
                    boolean revertDeferred = false;
                    for (WmsStockReservation rr : relRes) {
                        if (rr.getReservationStatus() == null || rr.getReservationStatus() != RS_RELEASED) {
                            allReleased = false;
                            break;
                        }
                        if (!Integer.valueOf(1).equals(rr.getRevertApplied())) {
                            revertDeferred = true;  // 回加补偿中
                        }
                    }
                    if (!allReleased) {
                        // 订单已释放但 reservation 未全部 RELEASED = 脏态, 不掩盖
                        throw WmsExceptions.raise(ReservationErrorCode.UNKNOWN_STATE,
                            "order released but reservations inconsistent " + req.getOrderId());
                    }
                    ReleaseResult replay = new ReleaseResult();
                    replay.setOrderId(req.getOrderId());
                    replay.setRevertDeferred(revertDeferred);
                    idempotentService.markSuccess(idempotentKey, "OK", JSONUtil.toJsonStr(replay), null);
                    log.info("release replay (already released, revertDeferred={}), kv {}",
                        LogKv.kv("deferred", revertDeferred), LogKv.kv("orderId", req.getOrderId()));
                    return replay;
                }
                throw diagnoseOrderConflict(req.getOrderId(), false);
            }
            // 批量 reservation 1 -> 4
            List<WmsStockReservation> reservations = listPendingReservations(req.getOrderId());
            // A2: 读当前 Redis available + 按 sku 聚合回加量, flow after = current + 聚合量(预测回加后)
            Map<Long, Integer> availBySku = readAvailBySku(reservations);
            Map<Long, Integer> revertQtyBySku = new HashMap<>();
            for (WmsStockReservation r : reservations) {
                revertQtyBySku.merge(r.getSkuId(), r.getReservedQty(), Integer::sum);
            }
            List<ReleaseResult.RevertedItem> reverted = new ArrayList<>();
            Date now = new Date();
            String releaseEventId = null;
            for (WmsStockReservation r : reservations) {
                int ra = reservationMapper.casUpdateStatus(r.getId(), RS_PENDING, RS_RELEASED, r.getVersion(), OP_RELEASE, null, now);
                if (ra == 0) {
                    throw WmsExceptions.raise(ReservationErrorCode.CAS_CONFLICT, "reservation not PENDING " + r.getId());
                }
                int currentAvail = availBySku.getOrDefault(r.getSkuId(), 0);
                int postAvail = currentAvail + revertQtyBySku.getOrDefault(r.getSkuId(), 0);
                flowMapper.insert(buildReleaseFlow(r, currentAvail, postAvail));
                reverted.add(toReverted(r));
            }
            // Lua 回加 available (CAS 成功之后, R1 副作用后置; A1 幂等 Lua)
            boolean revertDeferred = false;
            try {
                InventoryKeys.Canonical canonical = reconstructCanonical(reservations);
                luaExecutor.executeRelease(canonical.keys(), String.valueOf(req.getOrderId()), canonical.itemsJson());
                // 标记 revert_applied=1
                for (WmsStockReservation r : reservations) {
                    reservationMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<WmsStockReservation>()
                            .eq(WmsStockReservation::getId, r.getId())
                            .set(WmsStockReservation::getRevertApplied, 1));
                }
            } catch (Exception luaEx) {
                // R1: 回加失败, 写 RELEASE_REVERT_PENDING 补偿事件 (A1 幂等 Lua 保证补偿重试不超加)
                releaseEventId = writeRevertPendingEvent(req, reservations, luaEx);
                revertDeferred = true;
                log.error("release lua revert fail, defer compensate, kv {} err {}",
                    LogKv.kv("orderId", req.getOrderId()), luaEx.getMessage());
            }
            ReleaseResult result = new ReleaseResult();
            result.setOrderId(req.getOrderId());
            result.setRevertedItems(reverted);
            result.setRevertDeferred(revertDeferred);
            // 回加失败也视为释放成功(订单/reservation 已 RELEASED), 仅后台补偿回加;
            // 下游据此不重试 release, 可查询 revert_applied
            idempotentService.markSuccess(idempotentKey, "OK", JSONUtil.toJsonStr(result), null);
            if (revertDeferred) {
                log.warn("release ok but revert deferred, compensate eventId={}, kv {} {}",
                    releaseEventId, LogKv.kv("orderId", req.getOrderId()), LogKv.kv("traceId", MDC.get("traceId")));
            } else {
                log.info("release ok, kv {} {}", LogKv.kv("orderId", req.getOrderId()), LogKv.kv("traceId", MDC.get("traceId")));
            }
            return result;
        } finally {
            lockTemplate.releaseLock(lock);
        }
    }

    // ============================ helpers ============================

    private String buildKey(Long orderId, String op, String businessNo) {
        return orderId + ":" + op + ":" + businessNo;
    }

    private List<ReserveItem> aggregateBySku(List<ReserveLine> lines) {
        Map<Long, Integer> map = new HashMap<>();
        for (ReserveLine l : lines) {
            map.merge(l.getSkuId(), l.getQty(), Integer::sum);
        }
        return map.entrySet().stream().map(e -> new ReserveItem(e.getKey(), e.getValue())).collect(Collectors.toList());
    }

    private boolean isAlreadyDone(String key) {
        var log = idempotentService.load(key);
        return log != null && log.getProcessStatus() != null && (log.getProcessStatus() == 2 || log.getProcessStatus() == 3);
    }

    private List<WmsStockReservation> listPendingReservations(Long orderId) {
        return reservationMapper.selectList(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsStockReservation>()
                .eq(WmsStockReservation::getOrderId, orderId)
                .eq(WmsStockReservation::getReservationStatus, RS_PENDING));
    }

    private InventoryKeys.Canonical reconstructCanonical(List<WmsStockReservation> reservations) {
        Map<Long, Integer> map = new HashMap<>();
        for (WmsStockReservation r : reservations) {
            map.merge(r.getSkuId(), r.getReservedQty(), Integer::sum);
        }
        List<ReserveItem> items = map.entrySet().stream().map(e -> new ReserveItem(e.getKey(), e.getValue())).collect(Collectors.toList());
        return InventoryKeys.build(items);
    }

    /** H1 第三态: affected=0 后 SELECT 细分 */
    private ServiceException diagnoseOrderConflict(Long orderId, boolean isConfirm) {
        WmsOutboundOrder latest = orderMapper.selectById(orderId);
        if (latest == null) {
            return WmsExceptions.raise(ReservationErrorCode.UNKNOWN_STATE, "order missing " + orderId);
        }
        Integer s = latest.getOrderStatus();
        if (isConfirm) {
            if (s != null && s == ORDER_PICKING) {
                return WmsExceptions.raise(ReservationErrorCode.ORDER_ALREADY_CONFIRMED);
            }
            if (s != null && s == ORDER_CANCELLED) {
                return WmsExceptions.raise(ReservationErrorCode.ORDER_ALREADY_RELEASED);
            }
        } else {
            if (s != null && s == ORDER_PICKING) {
                return WmsExceptions.raise(ReservationErrorCode.ORDER_ALREADY_CONFIRMED, "already confirmed, release invalid");
            }
            if (s != null && s == ORDER_CANCELLED) {
                return WmsExceptions.raise(ReservationErrorCode.ORDER_ALREADY_RELEASED);
            }
        }
        return WmsExceptions.raise(ReservationErrorCode.UNKNOWN_STATE, "order status=" + s);
    }

    private WmsInventoryFlow buildFlow(ReserveRequest req, ReserveLine line, String bizType, String opType,
                                      ReserveLuaResult.Item delta, Date now) {
        WmsInventoryFlow f = new WmsInventoryFlow();
        f.setFlowNo("F" + IdUtil.getSnowflakeNextIdStr());
        f.setBizNo(req.getBusinessNo());
        f.setBizType(bizType);
        f.setOperationType(opType);
        f.setWarehouseId(req.getWarehouseId());
        f.setOwnerId(req.getOwnerId());
        f.setProductId(line.getProductId());
        f.setSkuId(line.getSkuId());
        f.setCategoryId(line.getCategoryId());
        f.setGoodsStatus(line.getGoodsStatus());
        f.setChangeQty(-line.getQty());
        if (delta != null) {
            f.setBeforeAvailableQty(delta.getBefore());
            f.setAfterAvailableQty(delta.getAfter());
        }
        f.setSourceOrderNo(req.getOrderNo());
        f.setSourceOrderItemId(line.getOrderItemId());
        return f;
    }

    /** A2: 读 reservations 涉及 sku 的当前 Redis available */
    private Map<Long, Integer> readAvailBySku(List<WmsStockReservation> reservations) {
        List<Long> skuIds = reservations.stream().map(WmsStockReservation::getSkuId).distinct().collect(Collectors.toList());
        return luaExecutor.readAvailable(skuIds);
    }

    private WmsInventoryFlow buildConfirmFlow(WmsStockReservation r, int currentAvail) {
        WmsInventoryFlow f = baseFlow(r, "OUTBOUND", "DECREASE");
        f.setChangeQty(-r.getReservedQty());
        // A2: confirm 不动 available, before=after=当前真值
        f.setBeforeAvailableQty(currentAvail);
        f.setAfterAvailableQty(currentAvail);
        return f;
    }

    private WmsInventoryFlow buildReleaseFlow(WmsStockReservation r, int beforeAvail, int afterAvail) {
        WmsInventoryFlow f = baseFlow(r, "OUTBOUND", "RELEASE");
        f.setChangeQty(r.getReservedQty());
        // A2: release 回加, before=当前, after=回加后(预测), 对账据此判定
        f.setBeforeAvailableQty(beforeAvail);
        f.setAfterAvailableQty(afterAvail);
        return f;
    }

    private WmsInventoryFlow baseFlow(WmsStockReservation r, String bizType, String opType) {
        WmsInventoryFlow f = new WmsInventoryFlow();
        f.setFlowNo("F" + IdUtil.getSnowflakeNextIdStr());
        f.setBizNo(r.getBizNo());
        f.setBizType(bizType);
        f.setOperationType(opType);
        f.setWarehouseId(r.getWarehouseId());
        f.setOwnerId(r.getOwnerId());
        f.setProductId(r.getProductId());
        f.setSkuId(r.getSkuId());
        f.setCategoryId(r.getCategoryId());
        f.setGoodsStatus(r.getGoodsStatus());
        f.setSourceOrderNo(r.getOrderNo());
        f.setSourceOrderItemId(r.getOrderItemId());
        return f;
    }

    private ReleaseResult.RevertedItem toReverted(WmsStockReservation r) {
        ReleaseResult.RevertedItem it = new ReleaseResult.RevertedItem();
        it.setSkuId(r.getSkuId());
        it.setQty(r.getReservedQty());
        return it;
    }

    /** R1: 回加失败写补偿事件 */
    private String writeRevertPendingEvent(ReleaseRequest req, List<WmsStockReservation> reservations, Exception ex) {
        String eventId = "EVT" + IdUtil.getSnowflakeNextIdStr();
        InventoryKeys.Canonical canonical = reconstructCanonical(reservations);
        WmsInventoryCompensate c = new WmsInventoryCompensate();
        c.setEventId(eventId);
        c.setEventType("RELEASE_REVERT_PENDING");
        c.setBizKey(buildKey(req.getOrderId(), OP_RELEASE, req.getBusinessNo()));
        c.setOrderId(req.getOrderId());
        c.setReservationId(reservations.isEmpty() ? null : reservations.get(0).getId());
        c.setPayload(canonical.itemsJson());
        c.setCompensateStatus(0);
        c.setMaxRetry(5);
        c.setSlaDeadline(new Date(System.currentTimeMillis() + REVERT_SLA_SEC * 1000L));
        c.setNextRetryAt(new Date());
        c.setLastError(StrUtil.maxLength(ex.getMessage(), 480));
        compensateMapper.insert(c);
        return eventId;
    }

    /** DB 落库失败时 best-effort 回加 Redis, 失败再写补偿事件 */
    private void safeRevertRedis(List<String> keys, String reservationId, String itemsJson, String idempotentKey, Exception cause) {
        try {
            luaExecutor.executeRelease(keys, reservationId, itemsJson);
        } catch (Exception revEx) {
            WmsInventoryCompensate c = new WmsInventoryCompensate();
            c.setEventId("EVT" + IdUtil.getSnowflakeNextIdStr());
            c.setEventType("RELEASE_REVERT_PENDING");
            c.setBizKey(idempotentKey);
            c.setPayload(itemsJson);
            c.setCompensateStatus(0);
            c.setMaxRetry(5);
            c.setSlaDeadline(new Date(System.currentTimeMillis() + REVERT_SLA_SEC * 1000L));
            c.setNextRetryAt(new Date());
            c.setLastError(StrUtil.maxLength(revEx.getMessage(), 480));
            compensateMapper.insert(c);
            log.error("safeRevertRedis also failed, compensate deferred, kv {} err {}", LogKv.kv("key", idempotentKey), revEx.getMessage());
        }
    }

    // ---- replay ----

    private ReserveResult buildReserveResult(ReserveRequest req, ReserveLuaResult lua) {
        ReserveResult r = new ReserveResult();
        r.setOrderId(req.getOrderId());
        r.setItems(lua.getItems().stream().map(it -> {
            ReserveResult.ItemDelta d = new ReserveResult.ItemDelta();
            d.setSkuId(Long.valueOf(it.getSkuId()));
            d.setBefore(it.getBefore());
            d.setAfter(it.getAfter());
            d.setQty(it.getQty());
            return d;
        }).collect(Collectors.toList()));
        return r;
    }

    private ReserveResult replayReserve(AcquireResult ac) {
        return replayReserveLog(ac.getExisting());
    }

    private ReserveResult replayReserveLog(org.dromara.wms.domain.WmsIdempotentLog log) {
        if (log == null || !"OK".equals(log.getResultCode())) {
            throw WmsExceptions.raise(ReservationErrorCode.IDEMPOTENT_HIT, "first run failed");
        }
        return JSONUtil.toBean(log.getResultMsg(), ReserveResult.class);
    }

    private ConfirmResult replayConfirm(AcquireResult ac) {
        return replayConfirmLog(ac.getExisting());
    }

    private ConfirmResult replayConfirmLog(org.dromara.wms.domain.WmsIdempotentLog log) {
        if (log == null || !"OK".equals(log.getResultCode())) {
            throw WmsExceptions.raise(ReservationErrorCode.IDEMPOTENT_HIT);
        }
        return JSONUtil.toBean(log.getResultMsg(), ConfirmResult.class);
    }

    private ReleaseResult replayRelease(AcquireResult ac) {
        return replayReleaseLog(ac.getExisting());
    }

    private ReleaseResult replayReleaseLog(org.dromara.wms.domain.WmsIdempotentLog log) {
        if (log == null || !"OK".equals(log.getResultCode())) {
            throw WmsExceptions.raise(ReservationErrorCode.IDEMPOTENT_HIT);
        }
        return JSONUtil.toBean(log.getResultMsg(), ReleaseResult.class);
    }
}

package org.dromara.wms.service;

import org.dromara.wms.domain.WmsIdempotentLog;
import org.dromara.wms.service.dto.AcquireResult;

/**
 * 幂等服务基座
 * <p>
 * 基于 wms_idempotent_log 的 uk_idempotent_key UNIQUE 索引实现 INSERT-UNIQUE 双检 (S14/S17)。
 * R2 接管编排(心跳续期定时器/扫表清理 Job) 留 Handoff-3, 本基座只提供字段读写与一次性接管判定。
 *
 * <p>幂等键规约: {@code idempotentKey = orderId + ":" + operationType + ":" + businessNo}
 *
 * @author wms-ai
 */
public interface IdempotentService {

    /**
     * 尝试 acquire 幂等记录:
     * <ul>
     *   <li>{@link AcquireResult#FIRST} / {@link AcquireResult#TAKEOVER} → 调用方继续执行业务</li>
     *   <li>{@link AcquireResult#EXISTING} → 原样回放首次结果</li>
     *   <li>{@link AcquireResult#PROCESSING} / {@link AcquireResult#TAKEOVER_FAILED} → 稍后重试</li>
     * </ul>
     */
    AcquireResult tryAcquire(String idempotentKey, String bizNo, String bizType);

    /**
     * A3 fencing: 当前实例的 owner token (带进 reserve.lua 原子校验, 防 TOCTOU 双扣)
     */
    String getOwnerInstance();

    /**
     * 查询已有记录 (affected=0 诊断或回放)
     */
    WmsIdempotentLog load(String idempotentKey);

    /**
     * R3/A3 fencing: 校验当前实例仍是幂等记录的 owner (防接管后旧实例继续跑 Lua 双扣)。
     * 返回 false 表示已被接管, 调用方必须 abort。
     */
    boolean verifyOwnership(String idempotentKey);

    /**
     * A3 heartbeat: 续期 processing_expire_at + heartbeat_at (业务执行中调用, 防误判超时接管)
     */
    void heartbeat(String idempotentKey);

    /**
     * 标记成功并落 canonical items (R3 供重试复用)
     */
    void markSuccess(String idempotentKey, String resultCode, String resultMsg, String canonicalItems);

    /**
     * 标记失败
     */
    void markFail(String idempotentKey, String resultCode, String resultMsg);

}

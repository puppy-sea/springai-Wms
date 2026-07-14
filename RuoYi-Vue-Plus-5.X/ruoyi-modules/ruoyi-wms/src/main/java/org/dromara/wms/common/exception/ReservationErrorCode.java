package org.dromara.wms.common.exception;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 库存预占核心交易错误码
 * <p>
 * 遵循 T0-2 模块1 v2.0 设计 §5.3。
 * 异常统一通过底盘 {@code ServiceException} 抛出（{@code ServiceException} 为 final，
 * 故用 {@link WmsExceptions#raise(ReservationErrorCode)} 静态抛出，全局异常处理天然兼容）。
 *
 * @author wms-ai
 */
@Getter
@AllArgsConstructor
public enum ReservationErrorCode {

    /** 库存不足（整单失败） */
    STOCK_INSUFFICIENT(40001, "库存不足，整单预占失败", false),
    /** 幂等命中已完成记录 */
    IDEMPOTENT_HIT(40002, "幂等命中，返回首次结果", false),
    /** 幂等记录处理中未过期 */
    PROCESSING_IN_PROGRESS(40003, "请求处理中，请稍后重试", true),
    /** CAS 冲突，已按当前状态细分识别 */
    CAS_CONFLICT(40004, "状态冲突(CAS)，请按当前状态处理", false),
    /** release 时状态已 CONFIRMED */
    ORDER_ALREADY_CONFIRMED(40005, "订单已确认，释放无效", false),
    /** confirm 时状态已 RELEASED */
    ORDER_ALREADY_RELEASED(40006, "订单已释放/超时", false),
    /** affected=0 且 SELECT 状态异常（无人区） */
    UNKNOWN_STATE(40007, "未知状态，需人工介入", false),
    /** 预占单不存在 */
    RESERVATION_NOT_FOUND(40008, "预占单不存在", false),
    /** Redisson 加锁超时 */
    LOCK_TIMEOUT(40009, "加锁超时", true),
    /** Lua 执行失败/超时 */
    LUA_EXEC_FAIL(40010, "库存脚本执行失败", true),
    /** 回加延迟补偿（已释放，SLA 内补回） */
    RELEASE_REVERT_DEFERRED(40011, "已释放，回加延迟补偿中", false),
    /** Lua KEYS/items 顺序错配（系统级，代码 bug） */
    KEYS_ORDER_MISMATCH(40012, "库存脚本 KEYS 顺序校验失败", false),
    /** Redis 脑裂保护模式触发 */
    PROTECTIVE_MODE_ON(40013, "库存保护模式已触发，请稍后重试", true),
    /** MQ 已暂存待补偿 */
    COMPENSATE_DEFERRED(40014, "已暂存补偿事件", false);

    /** 错误码 */
    private final int code;
    /** 错误提示 */
    private final String msg;
    /** 是否可重试 */
    private final boolean retryable;

}

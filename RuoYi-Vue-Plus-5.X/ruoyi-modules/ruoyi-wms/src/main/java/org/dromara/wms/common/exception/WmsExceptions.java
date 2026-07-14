package org.dromara.wms.common.exception;

import org.dromara.common.core.exception.ServiceException;

/**
 * WMS 异常静态抛出工具
 * <p>
 * 底盘 {@link ServiceException} 为 final 类，不可继承。
 * 统一通过本工具抛 {@code ServiceException(code, msg)}，
 * 全局异常处理器天然兼容，返回 {@code R.fail(code, msg)}。
 *
 * <pre>{@code
 *   throw WmsExceptions.raise(ReservationErrorCode.STOCK_INSUFFICIENT);
 * }</pre>
 *
 * @author wms-ai
 */
public final class WmsExceptions {

    private WmsExceptions() {
    }

    /**
     * 按错误码抛出业务异常
     */
    public static ServiceException raise(ReservationErrorCode code) {
        return new ServiceException(code.getMsg(), code.getCode());
    }

    /**
     * 按错误码抛出业务异常，附带明细
     */
    public static ServiceException raise(ReservationErrorCode code, String detail) {
        return new ServiceException(code.getMsg(), code.getCode()).setDetailMessage(detail);
    }

}

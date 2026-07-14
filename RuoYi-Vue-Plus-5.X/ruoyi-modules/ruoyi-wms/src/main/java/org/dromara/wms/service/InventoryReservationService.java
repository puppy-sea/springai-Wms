package org.dromara.wms.service;

import org.dromara.wms.domain.bo.ConfirmRequest;
import org.dromara.wms.domain.bo.ReleaseRequest;
import org.dromara.wms.domain.bo.ReserveRequest;
import org.dromara.wms.domain.vo.ConfirmResult;
import org.dromara.wms.domain.vo.ReleaseResult;
import org.dromara.wms.domain.vo.ReserveResult;

/**
 * 库存预占核心交易服务 (reserve / confirm / release)
 * <p>
 * 详见 T0-2 模块1 v2.0 设计 §2/§3。
 * 幂等键 = orderId + ":" + operationType + ":" + businessNo。
 *
 * @author wms-ai
 */
public interface InventoryReservationService {

    /**
     * 出库预占 (All-or-Nothing, 整单失败)
     */
    ReserveResult reserve(ReserveRequest request);

    /**
     * 出库确认 (全量, PENDING -> CONFIRMED, 订单级 CAS)
     */
    ConfirmResult confirm(ConfirmRequest request);

    /**
     * 预占释放 (取消/超时, PENDING -> RELEASED, 订单级 CAS + Lua 回加)
     */
    ReleaseResult release(ReleaseRequest request);

}

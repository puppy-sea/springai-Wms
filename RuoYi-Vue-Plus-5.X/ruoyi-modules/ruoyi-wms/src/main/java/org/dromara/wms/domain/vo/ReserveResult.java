package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 出库预占结果
 *
 * @author wms-ai
 */
@Data
public class ReserveResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long orderId;
    private List<String> reservationNos;
    private List<String> flowIds;
    /** 各 SKU 扣减前后(来自 Lua) */
    private List<ItemDelta> items;

    @Data
    public static class ItemDelta implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long skuId;
        private Integer before;
        private Integer after;
        private Integer qty;
    }
}

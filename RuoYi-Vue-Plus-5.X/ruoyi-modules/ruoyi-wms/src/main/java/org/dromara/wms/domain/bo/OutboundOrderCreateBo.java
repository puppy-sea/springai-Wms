package org.dromara.wms.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 出库单创建 BO (建单, 非交易)
 *
 * @author wms-ai
 */
@Data
public class OutboundOrderCreateBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotNull(message = "仓库ID不能为空")
    private Long warehouseId;
    @NotNull(message = "货主ID不能为空")
    private Long ownerId;
    private Long customerId;
    private String orderType;
    private String sourceSystem;
    private String sourceOrderNo;
    @NotEmpty(message = "明细不能为空")
    private List<OutboundItemBo> items;

    @Data
    public static class OutboundItemBo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        @NotNull private Long productId;
        @NotNull private Long skuId;
        private Long categoryId;
        private String goodsStatus;
        @NotNull private Integer requestQty;
        private String batchNo;
    }
}

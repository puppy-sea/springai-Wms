package org.dromara.wms.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 预占请求行
 *
 * @author wms-ai
 */
@Data
public class ReserveLine implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 出库单明细ID */
    private Long orderItemId;
    /** 货品ID */
    private Long productId;
    /** SKU ID */
    private Long skuId;
    /** 货品分类ID */
    private Long categoryId;
    /** 货品状态字典值 */
    private String goodsStatus;
    /** 申请数量 */
    private Integer qty;

}

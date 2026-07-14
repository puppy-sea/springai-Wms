package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 库存汇总 VO
 *
 * @author wms-ai
 */
@Data
public class InventoryVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long warehouseId;
    private Long ownerId;
    private Long productId;
    private Long skuId;
    private String goodsStatus;
    private Integer totalQty;
    private Integer availableQty;
    private Integer lockedQty;
    private Integer frozenQty;
    private Integer version;
    private Integer status;
    private Date updateTime;
}

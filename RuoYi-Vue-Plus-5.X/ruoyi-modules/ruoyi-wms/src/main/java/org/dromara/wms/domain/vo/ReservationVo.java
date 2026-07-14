package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 预占记录 VO
 *
 * @author wms-ai
 */
@Data
public class ReservationVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String reservationNo;
    private String bizNo;
    private Long orderId;
    private String orderNo;
    private Long orderItemId;
    private Long warehouseId;
    private Long ownerId;
    private Long productId;
    private Long skuId;
    private String goodsStatus;
    private Integer requestQty;
    private Integer reservedQty;
    private Integer reservationStatus;
    private Integer revertApplied;
    private String idempotentKey;
    private Date expireTime;
    private Date confirmTime;
    private Date releaseTime;
    private String lastOp;
    private Date createTime;
}

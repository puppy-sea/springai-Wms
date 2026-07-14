package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 出库单 VO (列表/详情)
 *
 * @author wms-ai
 */
@Data
public class OutboundOrderVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String orderNo;
    private String bizNo;
    private String orderType;
    private Long warehouseId;
    private Long ownerId;
    private Long customerId;
    private String sourceSystem;
    private String sourceOrderNo;
    private Integer orderStatus;
    private Integer version;
    private Integer totalItemCount;
    private Integer totalQty;
    private Integer preOccupySuccess;
    private String remark;
    private Date createTime;
    private List<ItemVo> items;

    @Data
    public static class ItemVo implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long id;
        private Long orderId;
        private String orderNo;
        private Integer lineNo;
        private Long productId;
        private Long skuId;
        private String goodsStatus;
        private Integer requestQty;
        private Integer reservedQty;
        private Integer pickedQty;
        private Integer shippedQty;
        private Integer itemStatus;
        private String batchNo;
    }
}

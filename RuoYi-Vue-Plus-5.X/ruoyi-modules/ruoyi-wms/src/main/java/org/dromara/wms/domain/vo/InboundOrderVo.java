package org.dromara.wms.domain.vo;
import lombok.Data;
import java.util.List;

@Data
public class InboundOrderVo {
    private Long id;
    private String orderNo;
    private String orderType;
    private Long warehouseId;
    private Long ownerId;
    private Integer orderStatus;
    private Integer totalItemCount;
    private Integer totalQty;
    private String createTime;
    private List<ItemVo> items;

    @Data
    public static class ItemVo {
        private Long id;
        private Integer lineNo;
        private Long skuId;
        private Integer expectQty;
        private Integer receivedQty;
        private Integer itemStatus;
        private String batchNo;
        private Long locationId;
    }
}

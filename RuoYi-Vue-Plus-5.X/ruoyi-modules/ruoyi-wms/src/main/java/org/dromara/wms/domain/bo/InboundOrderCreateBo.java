package org.dromara.wms.domain.bo;
import lombok.Data;
import java.util.List;

@Data
public class InboundOrderCreateBo {
    private Long warehouseId;
    private Long ownerId;
    private Long supplierId;
    private String orderType;
    private String sourceSystem;
    private String sourceOrderNo;
    private List<InboundLineBo> items;
}

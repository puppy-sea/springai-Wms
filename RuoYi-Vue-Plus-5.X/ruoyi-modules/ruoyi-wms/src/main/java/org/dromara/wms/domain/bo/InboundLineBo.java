package org.dromara.wms.domain.bo;
import lombok.Data;
import java.util.Date;

@Data
public class InboundLineBo {
    private Long productId;
    private Long skuId;
    private Long categoryId;
    private String goodsStatus;
    private Integer expectQty;
    private String batchNo;
    private Date productionDate;
    private Date expiryDate;
    private Long locationId;
}

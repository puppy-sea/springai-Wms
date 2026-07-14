package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
import java.util.Date;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_inbound_order_item")
public class WmsInboundOrderItem extends WmsBaseEntity {
    @TableId(value = "id")
    private Long id;
    private Long orderId;
    private String orderNo;
    private Integer lineNo;
    private Long productId;
    private Long skuId;
    private Long categoryId;
    private String goodsStatus;
    private Integer expectQty;
    private Integer receivedQty;
    private Integer putawayQty;
    private Integer itemStatus;
    private String batchNo;
    private Date productionDate;
    private Date expiryDate;
    private Long locationId;
    private String remark;
}

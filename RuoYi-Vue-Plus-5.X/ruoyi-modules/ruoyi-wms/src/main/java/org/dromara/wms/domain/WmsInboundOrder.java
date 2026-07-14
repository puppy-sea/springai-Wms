package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_inbound_order")
public class WmsInboundOrder extends WmsBaseEntity {
    @TableId(value = "id")
    private Long id;
    private String orderNo;
    private String bizNo;
    private String orderType;
    private Long warehouseId;
    private Long ownerId;
    private Long supplierId;
    private String sourceSystem;
    private String sourceOrderNo;
    private Integer orderStatus;
    private Integer totalItemCount;
    private Integer totalQty;
    private String remark;
}

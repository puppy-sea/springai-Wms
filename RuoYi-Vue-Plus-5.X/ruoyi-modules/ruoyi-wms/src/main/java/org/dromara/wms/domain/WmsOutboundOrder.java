package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

/**
 * 出库单表 wms_outbound_order
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_outbound_order")
public class WmsOutboundOrder extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 出库单号 */
    private String orderNo;
    /** 业务单号 */
    private String bizNo;
    /** 单据类型 SALE/TRANSFER/RETURN_SUPPLIER/ADJUST */
    private String orderType;
    /** 仓库ID */
    private Long warehouseId;
    /** 货主ID */
    private Long ownerId;
    /** 客户ID */
    private Long customerId;
    /** 来源系统 */
    private String sourceSystem;
    /** 来源单号 */
    private String sourceOrderNo;
    /** 单据状态 0新建 1预占中 2预占成功 3拣货中 4已出库 5失败 6已取消 */
    private Integer orderStatus;
    /** 乐观锁版本号 (订单级 CAS) */
    private Integer version;
    /** 明细行数 */
    private Integer totalItemCount;
    /** 总数量 */
    private Integer totalQty;
    /** 是否预占成功 0否 1是 */
    private Integer preOccupySuccess;
    /** 备注 */
    private String remark;

}

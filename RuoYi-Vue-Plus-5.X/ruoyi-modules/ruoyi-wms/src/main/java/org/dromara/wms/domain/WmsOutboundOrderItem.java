package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

/**
 * 出库单明细表 wms_outbound_order_item
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_outbound_order_item")
public class WmsOutboundOrderItem extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 出库单ID */
    private Long orderId;
    /** 出库单号 */
    private String orderNo;
    /** 行号 */
    private Integer lineNo;
    /** 货品ID */
    private Long productId;
    /** SKU ID */
    private Long skuId;
    /** 货品分类ID */
    private Long categoryId;
    /** 期望货品状态字典值 */
    private String goodsStatus;
    /** 申请数量 */
    private Integer requestQty;
    /** 已预占数量 */
    private Integer reservedQty;
    /** 已拣数量 */
    private Integer pickedQty;
    /** 已出库数量 */
    private Integer shippedQty;
    /** 明细状态 0新建 1预占中 2预占成功 3拣货中 4已完成 5失败 6取消 */
    private Integer itemStatus;
    /** 指定批次号 */
    private String batchNo;
    /** 备注 */
    private String remark;

}

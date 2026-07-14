package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 库存流水表 wms_inventory_flow
 * <p>
 * 单向追加不可变 (宪法 C3): 仅 INSERT, 不提供 update/逻辑删除。
 *
 * @author wms-ai
 */
@Data
@TableName("wms_inventory_flow")
public class WmsInventoryFlow implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** 流水号 */
    private String flowNo;
    /** 业务单号 */
    private String bizNo;
    /** 业务类型 INBOUND/OUTBOUND/ADJUST/LOCK/UNLOCK */
    private String bizType;
    /** 操作类型 INCREASE/DECREASE/LOCK/FREEZE/RELEASE */
    private String operationType;
    /** 仓库ID */
    private Long warehouseId;
    /** 货主ID */
    private Long ownerId;
    /** 货品ID */
    private Long productId;
    /** SKU ID */
    private Long skuId;
    /** 货品分类ID */
    private Long categoryId;
    /** 库存汇总ID */
    private Long inventoryId;
    /** 库存明细ID */
    private Long inventoryDetailId;
    /** 库位ID */
    private Long locationId;
    /** 批次号 */
    private String batchNo;
    /** 货品状态字典值 */
    private String goodsStatus;
    /** 变更数量 */
    private Integer changeQty;
    /** 变更前总库存 */
    private Integer beforeTotalQty;
    /** 变更后总库存 */
    private Integer afterTotalQty;
    /** 变更前可用库存 */
    private Integer beforeAvailableQty;
    /** 变更后可用库存 */
    private Integer afterAvailableQty;
    /** 变更前锁定库存 */
    private Integer beforeLockedQty;
    /** 变更后锁定库存 */
    private Integer afterLockedQty;
    /** 变更前冻结库存 */
    private Integer beforeFrozenQty;
    /** 变更后冻结库存 */
    private Integer afterFrozenQty;
    /** 来源单号 */
    private String sourceOrderNo;
    /** 来源单据明细ID */
    private Long sourceOrderItemId;
    /** 备注 */
    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private Long createBy;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

}

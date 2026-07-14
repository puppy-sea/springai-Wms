package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

import java.util.Date;

/**
 * 库存明细表 wms_inventory_detail (库位/批次/效期/货品状态维度)
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_inventory_detail")
public class WmsInventoryDetail extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 库存汇总ID */
    private Long inventoryId;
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
    /** 库位ID */
    private Long locationId;
    /** 批次号 */
    private String batchNo;
    /** 生产日期 */
    private Date productionDate;
    /** 过期日期 */
    private Date expiryDate;
    /** 货品状态字典值 */
    private String goodsStatus;
    /** 总库存 */
    private Integer totalQty;
    /** 可用库存 */
    private Integer availableQty;
    /** 锁定库存 */
    private Integer lockedQty;
    /** 冻结库存 */
    private Integer frozenQty;
    /** 占用状态 1可用 2锁定 3冻结 */
    private Integer occupyStatus;
    /** 版本号 */
    private Integer version;
    /** 状态 1正常 0停用 */
    private Integer status;
    /** 备注 */
    private String remark;

}

package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

/**
 * 库存汇总表 wms_inventory
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_inventory")
public class WmsInventory extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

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
    /** 版本号 */
    private Integer version;
    /** 记录状态 1正常 0停用 */
    private Integer status;
    /** 备注 */
    private String remark;

}

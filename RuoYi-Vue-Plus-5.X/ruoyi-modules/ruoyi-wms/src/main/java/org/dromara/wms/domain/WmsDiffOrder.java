package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

import java.util.Date;

/**
 * 确认后缺货差异单 wms_diff_order (R6)
 * <p>
 * confirm 后拣货实物不足触发, 绝不回退 reservation 状态。
 * available 修复仅经 RESTOCK 路径, 绝不调用 release.lua 二次释放。
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_diff_order")
public class WmsDiffOrder extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 差异单号 */
    private String diffNo;
    /** 关联预占单ID (reservation 仍 CONFIRMED 不改) */
    private Long reservationId;
    /** 出库单ID */
    private Long orderId;
    /** 出库单明细ID */
    private Long orderItemId;
    /** 仓库ID */
    private Long warehouseId;
    /** 货主ID */
    private Long ownerId;
    /** 货品ID */
    private Long productId;
    /** SKU ID */
    private Long skuId;
    /** 货品状态字典值 */
    private String goodsStatus;
    /** 短缺数量 */
    private Integer shortageQty;
    /** 差异类型 LOSS盘亏报损/RESTOCK可补货 */
    private String diffType;
    /** 差异状态 0待处理 1盘亏中 2可补货中 3盘亏完成 4补货完成 */
    private Integer diffStatus;
    /** 反向流水ID (报损减总库存) */
    private Long reverseFlowId;
    /** 补货流水ID (available += 缺口) */
    private Long restockFlowId;
    /** 下游撤销/补发事件ID (R5 跨系统幂等) */
    private String downstreamEventId;
    /** 处理人 */
    private Long handleBy;
    /** 处理时间 */
    private Date handleTime;
    /** 备注 */
    private String remark;

}

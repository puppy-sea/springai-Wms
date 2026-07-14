package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

import java.util.Date;

/**
 * 库存预占表 wms_stock_reservation
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_stock_reservation")
public class WmsStockReservation extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 预占单号 */
    private String reservationNo;
    /** 业务单号 */
    private String bizNo;
    /** 出库单ID */
    private Long orderId;
    /** 出库单号 */
    private String orderNo;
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
    /** 货品分类ID */
    private Long categoryId;
    /** 货品状态字典值 */
    private String goodsStatus;
    /** 请求预占数量 */
    private Integer requestQty;
    /** 实际预占数量 */
    private Integer reservedQty;
    /** 状态 0初始化 1预占成功 2预占失败 3已确认扣减 4已释放 */
    private Integer reservationStatus;
    /** 乐观锁版本号 (S16 CAS) */
    private Integer version;
    /** 失败原因 */
    private String failReason;
    /** 幂等键 */
    private String idempotentKey;
    /** 预占过期时间 */
    private Date expireTime;
    /** 确认扣减时间 */
    private Date confirmTime;
    /** 释放时间 */
    private Date releaseTime;
    /** 释放回加是否已应用 0否 1是 (R1) */
    private Integer revertApplied;
    /** 释放补偿事件ID (R1, 关联 wms_inventory_compensate.event_id) */
    private String releaseEventId;
    /** 最后操作类型 PREEMPT/CONFIRM/RELEASE/SHORT_PICK (H1 第三态识别) */
    private String lastOp;
    /** 备注 */
    private String remark;

}

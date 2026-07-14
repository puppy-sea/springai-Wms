package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

import java.util.Date;

/**
 * 库存补偿事件表 wms_inventory_compensate (R1/S15)
 *
 * @author wms-ai
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_inventory_compensate")
public class WmsInventoryCompensate extends WmsBaseEntity {

    @TableId(value = "id")
    private Long id;

    /** 补偿事件ID (全局唯一, MQ 重发复用此ID, R5) */
    private String eventId;
    /** 事件类型 RELEASE_REVERT_PENDING/MQ_RETRY_PENDING */
    private String eventType;
    /** 业务键 (=幂等键, R5 跨系统) */
    private String bizKey;
    /** 关联预占单ID */
    private Long reservationId;
    /** 关联出库单ID */
    private Long orderId;
    /** 补偿负载 JSON */
    private String payload;
    /** 补偿状态 0待处理 1成功 2重试中 3失败死信 */
    private Integer compensateStatus;
    /** 已重试次数 */
    private Integer retryCount;
    /** 最大重试次数 */
    private Integer maxRetry;
    /** 下次重试时间 */
    private Date nextRetryAt;
    /** SLA 截止时间 (R1 默认 +60s) */
    private Date slaDeadline;
    /** 最近失败原因 */
    private String lastError;
    /** 备注 */
    private String remark;

}

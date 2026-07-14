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
 * 幂等日志表 wms_idempotent_log
 * <p>
 * wms_idempotent_log 表无 create_by/update_by/deleted 列, 故不继承 WmsBaseEntity。
 * idempotent_key 走 UNIQUE 索引 (G4), INSERT 冲突即命中已存在记录。
 * process_status: 0初始化 1处理中 2处理成功 3处理失败。
 *
 * @author wms-ai
 */
@Data
@TableName("wms_idempotent_log")
public class WmsIdempotentLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** 幂等键 (UNIQUE, orderId:operationType:businessNo) */
    private String idempotentKey;
    /** 业务单号 */
    private String bizNo;
    /** 业务类型 */
    private String bizType;
    /** 来源系统 */
    private String sourceSystem;
    /** 来源消息ID */
    private String sourceMessageId;
    /** 处理状态 0初始化 1处理中 2处理成功 3处理失败 */
    private Integer processStatus;
    /** 处理超时时间 (R2 接管判定) */
    private Date processingExpireAt;
    /** 持有实例标识 (R2 CAS 抢占) */
    private String ownerInstance;
    /** 心跳续期时间 (R2) */
    private Date heartbeatAt;
    /** 标准 item 序列 JSON (R3, 首次排序后供重试复用) */
    private String canonicalItems;
    /** 处理时间 */
    private Date processTime;
    /** 结果编码 */
    private String resultCode;
    /** 结果信息 */
    private String resultMsg;
    /** 备注 */
    private String remark;

    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

}

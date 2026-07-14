package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 状态机配置表 wms_state_config
 * <p>
 * 定义每个实体的合法状态迁移: entity_type + from_status + action → to_status
 * 替代硬编码 if(status==X) update status=Y 的意大利面
 */
@Data
@TableName("wms_state_config")
public class WmsStateConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** 实体类型 RESERVATION/OUTBOUND_ORDER/DIFF_ORDER/WAVE */
    private String entityType;
    /** 源状态 */
    private Integer fromStatus;
    /** 目标状态 */
    private Integer toStatus;
    /** 触发动作 PREEMPT/CONFIRM/RELEASE/CANCEL/TIMEOUT/LOSS/RESTOCK */
    private String action;
    /** 守卫条件 (SpEL表达式, 可空) */
    private String guardCondition;
    /** 描述 */
    private String description;
    /** 是否启用 */
    private Integer enabled;
    private Date createTime;
    private Date updateTime;
}

package org.dromara.wms.common.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * WMS 实体基类
 * <p>
 * wms 表审计字段为 create_by/create_time/update_by/update_time/deleted，
 * 与底盘 {@code BaseEntity}（含 create_dept）不同，故独立定义。
 * wms 表全部走非租户隔离（无 tenant_id，已加入 tenant.excludes）。
 *
 * @author wms-ai
 */
@Data
public class WmsBaseEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 创建人
     */
    @TableField(fill = FieldFill.INSERT)
    private Long createBy;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    /**
     * 更新人
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updateBy;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    /**
     * 逻辑删除标记（0存在 1删除）
     */
    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;

}

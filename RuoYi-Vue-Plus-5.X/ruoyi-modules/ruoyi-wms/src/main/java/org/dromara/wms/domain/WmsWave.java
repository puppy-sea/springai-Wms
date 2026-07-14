package org.dromara.wms.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_wave")
public class WmsWave extends WmsBaseEntity {
    @TableId(value = "id")
    private Long id;
    private String waveNo;
    private String waveName;
    private Long warehouseId;
    private Integer waveStatus;
    private Integer orderCount;
    private Integer totalQty;
    private String strategy;
    private String aiSuggestion;
    private String remark;
}

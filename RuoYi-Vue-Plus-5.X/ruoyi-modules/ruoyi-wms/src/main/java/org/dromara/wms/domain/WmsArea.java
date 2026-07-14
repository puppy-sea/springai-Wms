package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_area")
public class WmsArea extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private Long warehouseId;
    private String areaCode;
    private String areaName;
    private String areaType;
    private Integer sortOrder;
    private Integer status;
    private String remark;
}

package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_location")
public class WmsLocation extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private Long warehouseId;
    private Long areaId;
    private String locationCode;
    private String locationName;
    private String locationType;
    private Integer capacity;
    private Integer pickPriority;
    private Integer status;
    private Integer lockStatus;
    private String remark;
}

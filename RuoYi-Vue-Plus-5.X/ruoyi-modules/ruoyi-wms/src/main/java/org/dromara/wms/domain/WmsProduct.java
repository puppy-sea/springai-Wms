package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_product")
public class WmsProduct extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private String productCode;
    private String productName;
    private Long categoryId;
    private String brandName;
    private String productType;
    private String unit;
    private Integer shelfLifeDays;
    private String temperatureZone;
    private Integer status;
    private String remark;
}

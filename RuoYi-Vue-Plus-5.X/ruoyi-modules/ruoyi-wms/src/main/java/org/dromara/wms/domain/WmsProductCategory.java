package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_product_category")
public class WmsProductCategory extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private Long parentId;
    private String categoryCode;
    private String categoryName;
    private Integer categoryLevel;
    private Integer sortOrder;
    private Integer status;
    private String remark;
}

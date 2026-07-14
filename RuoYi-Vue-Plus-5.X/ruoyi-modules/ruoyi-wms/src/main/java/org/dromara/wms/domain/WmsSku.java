package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
import java.math.BigDecimal;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_sku")
public class WmsSku extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private Long productId;
    private Long categoryId;
    private String skuCode;
    private String skuName;
    private String modelNo;
    private String specJson;
    private String barcode;
    private String brandName;
    private String unit;
    private BigDecimal weight;
    private BigDecimal length;
    private BigDecimal width;
    private BigDecimal height;
    private Integer status;
    private String remark;
}

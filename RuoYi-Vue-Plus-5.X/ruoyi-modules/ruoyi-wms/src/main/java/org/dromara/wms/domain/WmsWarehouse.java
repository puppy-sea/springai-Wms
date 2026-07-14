package org.dromara.wms.domain;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.wms.common.domain.WmsBaseEntity;
@Data @EqualsAndHashCode(callSuper = true) @TableName("wms_warehouse")
public class WmsWarehouse extends WmsBaseEntity {
    @TableId(value = "id") private Long id;
    private String warehouseCode;
    private String warehouseName;
    private String warehouseType;
    private String principal;
    private String phone;
    private String province;
    private String city;
    private String district;
    private String address;
    private Integer status;
    private String remark;
}

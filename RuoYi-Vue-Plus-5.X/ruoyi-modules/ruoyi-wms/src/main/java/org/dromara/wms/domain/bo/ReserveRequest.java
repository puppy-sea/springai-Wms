package org.dromara.wms.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 出库预占请求
 *
 * @author wms-ai
 */
@Data
public class ReserveRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotNull(message = "出库单ID不能为空")
    private Long orderId;
    @NotEmpty(message = "出库单号不能为空")
    private String orderNo;
    @NotNull(message = "仓库ID不能为空")
    private Long warehouseId;
    @NotNull(message = "货主ID不能为空")
    private Long ownerId;
    @NotEmpty(message = "预占明细不能为空")
    private List<ReserveLine> lines;
    /** OMS 下单号(幂等键 businessNo 段) */
    @NotEmpty(message = "businessNo不能为空")
    private String businessNo;
    /** 预占过期秒数, 默认 1800 */
    private Integer expireSeconds;
}

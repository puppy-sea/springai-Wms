package org.dromara.wms.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 出库确认请求
 *
 * @author wms-ai
 */
@Data
public class ConfirmRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotNull(message = "出库单ID不能为空")
    private Long orderId;
    /** 出库批次号(幂等键 businessNo 段) */
    @NotEmpty(message = "businessNo不能为空")
    private String businessNo;
}

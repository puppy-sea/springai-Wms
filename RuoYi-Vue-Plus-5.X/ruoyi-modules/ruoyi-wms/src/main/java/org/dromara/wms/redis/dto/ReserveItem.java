package org.dromara.wms.redis.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 预占请求项
 *
 * @author wms-ai
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReserveItem implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * SKU ID
     */
    private Long skuId;

    /**
     * 预占数量
     */
    private Integer qty;

}

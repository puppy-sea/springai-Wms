package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 预占释放结果
 *
 * @author wms-ai
 */
@Data
public class ReleaseResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long orderId;
    private List<String> flowIds;
    /** 回加的 SKU 列表 */
    private List<RevertedItem> revertedItems;
    /** 回加是否延迟补偿(R1) */
    private boolean revertDeferred;

    @Data
    public static class RevertedItem implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private Long skuId;
        private Integer qty;
    }
}

package org.dromara.wms.ai;

import lombok.Data;
import java.io.Serializable;

/**
 * 库存异常事件 DTO
 */
@Data
public class AnomalyEvent implements Serializable {
    private Long skuId;
    private String anomalyType;  // OVER_COUNT / UNDER_COUNT / REDIS_MISSING
    private Integer actual;       // Redis 实际值
    private Integer expected;     // flow 期望值

    public AnomalyEvent() {}

    public AnomalyEvent(Long skuId, String anomalyType, Integer actual, Integer expected) {
        this.skuId = skuId;
        this.anomalyType = anomalyType;
        this.actual = actual;
        this.expected = expected;
    }
}

package org.dromara.wms.ai;

import lombok.Data;
import java.io.Serializable;

/**
 * AI 诊断报告 DTO
 */
@Data
public class AnomalyReport implements Serializable {
    /** 根因分析 */
    private String rootCause;
    /** 处置建议 */
    private String suggestion;
    /** 置信度 (high/medium/low) */
    private String confidence;
    /** 原始 LLM 返回 */
    private String rawResponse;
    /** 是否降级(非 AI 输出) */
    private boolean degraded;
}

package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.wms.ai.AnomalyEvent;
import org.dromara.wms.ai.AnomalyReport;
import org.dromara.wms.ai.InventoryAnomalyAgent;
import org.springframework.web.bind.annotation.*;

/**
 * AI 库存异常诊断端点
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/ai")
public class WmsAiController {

    private final InventoryAnomalyAgent anomalyAgent;

    @SaCheckLogin
    @PostMapping("/diagnose")
    public R<AnomalyReport> diagnose(
            @RequestParam Long skuId,
            @RequestParam String anomalyType,
            @RequestParam Integer actual,
            @RequestParam Integer expected) {
        AnomalyEvent event = new AnomalyEvent(skuId, anomalyType, actual, expected);
        AnomalyReport report = anomalyAgent.diagnose(event);
        return R.ok(report);
    }
}

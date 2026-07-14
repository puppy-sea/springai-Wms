package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.wms.domain.WmsDiffOrder;
import org.dromara.wms.service.WmsDiffOrderService;
import org.springframework.web.bind.annotation.*;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/diff")
public class WmsDiffOrderController {
    private final WmsDiffOrderService diffOrderService;

    @SaCheckLogin
    @PostMapping("/short-pick")
    public R<WmsDiffOrder> reportShortPick(@RequestParam Long reservationId, @RequestParam Integer shortageQty, @RequestParam(defaultValue = "LOSS") String diffType) {
        return R.ok(diffOrderService.reportShortPick(reservationId, shortageQty, diffType));
    }

    @SaCheckLogin
    @PostMapping("/{id}/loss")
    public R<String> processLoss(@PathVariable Long id) { diffOrderService.processLoss(id); return R.ok("盘亏完成"); }

    @SaCheckLogin
    @PostMapping("/{id}/restock")
    public R<String> processRestock(@PathVariable Long id) { diffOrderService.processRestock(id); return R.ok("补货完成"); }
}

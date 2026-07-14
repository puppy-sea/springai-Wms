package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.wms.statemachine.EventProjectionService;
import org.dromara.wms.statemachine.StateMachineEngine;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 事件溯源 + 状态机管理端点 (卡片11)
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/state-machine")
public class StateMachineController {

    private final StateMachineEngine engine;
    private final EventProjectionService projectionService;

    /**
     * 查询某实体的状态机配置
     */
    @SaCheckLogin @GetMapping("/transitions")
    public R<List<?>> transitions(@RequestParam String entityType) {
        return R.ok(engine.getTransitions(entityType));
    }

    /**
     * 重建某 SKU 的完整库存状态 (flow 回放投影)
     */
    @GetMapping("/project")
    public R<Map<String, Object>> project(@RequestParam Long skuId) {
        return R.ok("操作成功", projectionService.projectFullState(skuId));
    }

    /**
     * 回放某 SKU 的最近 N 条 flow (审计)
     */
    @GetMapping("/replay")
    public R<List<?>> replay(@RequestParam Long skuId, @RequestParam(defaultValue = "10") int limit) {
        return R.ok("操作成功", projectionService.replayHistory(skuId, limit));
    }
}

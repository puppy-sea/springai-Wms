package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.wms.redis.InventoryProtectiveMode;
import org.springframework.web.bind.annotation.*;

/**
 * R4 脑裂保护模式 手动开关
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/protective-mode")
public class WmsProtectiveModeController {

    private final InventoryProtectiveMode mode;

    @SaCheckLogin
    @PostMapping("/on")
    public R<String> enable() {
        mode.enable();
        return R.ok("保护模式已开启, 新预占将被拒绝");
    }

    @SaCheckLogin
    @PostMapping("/off")
    public R<String> disable() {
        mode.disable();
        return R.ok("保护模式已关闭, 预占恢复");
    }

    @SaCheckLogin
    @GetMapping("/status")
    public R<String> status() {
        return R.ok(mode.isEnabled() ? "ON" : "OFF");
    }
}

package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.wms.domain.bo.ConfirmRequest;
import org.dromara.wms.domain.bo.ReleaseRequest;
import org.dromara.wms.domain.bo.ReserveRequest;
import org.dromara.wms.domain.vo.ConfirmResult;
import org.dromara.wms.domain.vo.ReleaseResult;
import org.dromara.wms.domain.vo.ReserveResult;
import org.dromara.wms.service.InventoryReservationService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 库存预占核心交易 冒烟端点
 *
 * @author wms-ai
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/wms/reservation")
public class InventoryReservationController {

    private final InventoryReservationService reservationService;

    @SaCheckLogin
    @PostMapping("/reserve")
    public R<ReserveResult> reserve(@Validated @RequestBody ReserveRequest request) {
        return R.ok(reservationService.reserve(request));
    }

    @SaCheckLogin
    @PostMapping("/confirm")
    public R<ConfirmResult> confirm(@Validated @RequestBody ConfirmRequest request) {
        return R.ok(reservationService.confirm(request));
    }

    @SaCheckLogin
    @PostMapping("/release")
    public R<ReleaseResult> release(@Validated @RequestBody ReleaseRequest request) {
        // 释放可能抛 RELEASE_REVERT_DEFERRED(已释放, 回加延迟补偿), 由全局异常处理返回对应码
        return R.ok(reservationService.release(request));
    }
}

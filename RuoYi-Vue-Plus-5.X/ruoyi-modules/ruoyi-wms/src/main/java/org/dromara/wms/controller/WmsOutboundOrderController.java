package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsOutboundOrder;
import org.dromara.wms.domain.bo.OutboundOrderCreateBo;
import org.dromara.wms.domain.vo.OutboundOrderVo;
import org.dromara.wms.service.WmsOutboundOrderService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 出库单管理 (配套展示, 非核心交易)
 *
 * @author wms-ai
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/outbound")
public class WmsOutboundOrderController {

    private final WmsOutboundOrderService orderService;

    @SaCheckLogin
    @GetMapping("/list")
    public TableDataInfo<WmsOutboundOrder> list(
        @RequestParam(defaultValue = "1") Integer pageNum,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) String orderNo,
        @RequestParam(required = false) Integer orderStatus,
        @RequestParam(required = false) Long warehouseId) {
        return orderService.list(pageNum, pageSize, orderNo, orderStatus, warehouseId);
    }

    @SaCheckLogin
    @GetMapping("/{id}")
    public R<OutboundOrderVo> detail(@PathVariable Long id) {
        return R.ok(orderService.detail(id));
    }

    @SaCheckLogin
    @PostMapping
    public R<Long> create(@Validated @RequestBody OutboundOrderCreateBo bo) {
        return R.ok(orderService.create(bo));
    }
}

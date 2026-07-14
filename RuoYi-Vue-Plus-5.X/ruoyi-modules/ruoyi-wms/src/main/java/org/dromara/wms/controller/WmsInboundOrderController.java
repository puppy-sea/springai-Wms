package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsInboundOrder;
import org.dromara.wms.domain.bo.InboundOrderCreateBo;
import org.dromara.wms.domain.vo.InboundOrderVo;
import org.dromara.wms.mapper.WmsInboundOrderMapper;
import org.dromara.wms.service.WmsInboundOrderService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * 入库管理 Controller (建单 + 入库 + 上架)
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/inbound")
public class WmsInboundOrderController {

    private final WmsInboundOrderMapper orderMapper;
    private final WmsInboundOrderService orderService;

    @SaCheckLogin
    @GetMapping("/list")
    public TableDataInfo<WmsInboundOrder> list(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) Integer orderStatus) {
        Page<WmsInboundOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsInboundOrder> w = new LambdaQueryWrapper<>();
        if (orderNo != null && !orderNo.isEmpty()) w.like(WmsInboundOrder::getOrderNo, orderNo);
        if (orderStatus != null) w.eq(WmsInboundOrder::getOrderStatus, orderStatus);
        w.orderByDesc(WmsInboundOrder::getCreateTime);
        return TableDataInfo.build(orderMapper.selectPage(page, w));
    }

    @SaCheckLogin
    @GetMapping("/{id}")
    public R<InboundOrderVo> detail(@PathVariable Long id) {
        return R.ok(orderService.detail(id));
    }

    @SaCheckLogin
    @PostMapping
    public R<Long> create(@Validated @RequestBody InboundOrderCreateBo bo) {
        return R.ok(orderService.create(bo));
    }

    @SaCheckLogin
    @PostMapping("/{id}/receive")
    public R<String> receive(@PathVariable Long id, @RequestParam(defaultValue = "UI") String businessNo) {
        orderService.receive(id, businessNo);
        return R.ok("入库成功");
    }

    @SaCheckLogin
    @PostMapping("/{orderId}/putaway/{itemId}")
    public R<String> putaway(@PathVariable Long orderId, @PathVariable Long itemId, @RequestParam Long locationId) {
        orderService.putaway(orderId, itemId, locationId);
        return R.ok("上架成功");
    }
}

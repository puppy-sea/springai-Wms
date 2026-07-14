package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsStockReservation;
import org.dromara.wms.mapper.WmsStockReservationMapper;
import org.springframework.web.bind.annotation.*;

/**
 * 预占记录查询 (配套展示)
 *
 * @author wms-ai
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/reservation")
public class WmsStockReservationController {

    private final WmsStockReservationMapper reservationMapper;

    @SaCheckLogin
    @GetMapping("/list")
    public TableDataInfo<WmsStockReservation> list(
        @RequestParam(defaultValue = "1") Integer pageNum,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) Long orderId,
        @RequestParam(required = false) Integer reservationStatus) {
        Page<WmsStockReservation> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsStockReservation> qw = new LambdaQueryWrapper<>();
        qw.eq(orderId != null, WmsStockReservation::getOrderId, orderId);
        qw.eq(reservationStatus != null, WmsStockReservation::getReservationStatus, reservationStatus);
        qw.orderByDesc(WmsStockReservation::getCreateTime);
        return TableDataInfo.build(reservationMapper.selectPage(page, qw));
    }
}

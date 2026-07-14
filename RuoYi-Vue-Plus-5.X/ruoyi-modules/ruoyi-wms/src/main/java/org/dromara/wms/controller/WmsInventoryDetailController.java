package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsInventoryDetail;
import org.dromara.wms.mapper.WmsInventoryDetailMapper;
import org.springframework.web.bind.annotation.*;

/**
 * 库存明细查询 (库位/批次/效期/货品状态维度)
 *
 * @author wms-ai
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/inventory-detail")
public class WmsInventoryDetailController {

    private final WmsInventoryDetailMapper inventoryDetailMapper;

    @SaCheckLogin
    @GetMapping("/list")
    public TableDataInfo<WmsInventoryDetail> list(
        @RequestParam(defaultValue = "1") Integer pageNum,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) Long skuId,
        @RequestParam(required = false) Long warehouseId,
        @RequestParam(required = false) Long locationId,
        @RequestParam(required = false) String batchNo,
        @RequestParam(required = false) Integer occupyStatus) {
        Page<WmsInventoryDetail> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsInventoryDetail> qw = new LambdaQueryWrapper<>();
        qw.eq(skuId != null, WmsInventoryDetail::getSkuId, skuId);
        qw.eq(warehouseId != null, WmsInventoryDetail::getWarehouseId, warehouseId);
        qw.eq(locationId != null, WmsInventoryDetail::getLocationId, locationId);
        qw.like(batchNo != null && !batchNo.isEmpty(), WmsInventoryDetail::getBatchNo, batchNo);
        qw.eq(occupyStatus != null, WmsInventoryDetail::getOccupyStatus, occupyStatus);
        qw.orderByDesc(WmsInventoryDetail::getExpiryDate);
        return TableDataInfo.build(inventoryDetailMapper.selectPage(page, qw));
    }
}

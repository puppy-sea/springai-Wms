package org.dromara.wms.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsInventory;
import org.dromara.wms.mapper.WmsInventoryMapper;
import org.springframework.web.bind.annotation.*;

/**
 * 库存查询 (配套展示)
 *
 * @author wms-ai
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/inventory")
public class WmsInventoryController {

    private final WmsInventoryMapper inventoryMapper;

    @SaCheckLogin
    @GetMapping("/list")
    public TableDataInfo<WmsInventory> list(
        @RequestParam(defaultValue = "1") Integer pageNum,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) Long skuId,
        @RequestParam(required = false) Long warehouseId,
        @RequestParam(required = false) Long ownerId) {
        Page<WmsInventory> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsInventory> qw = new LambdaQueryWrapper<>();
        qw.eq(skuId != null, WmsInventory::getSkuId, skuId);
        qw.eq(warehouseId != null, WmsInventory::getWarehouseId, warehouseId);
        qw.eq(ownerId != null, WmsInventory::getOwnerId, ownerId);
        qw.orderByDesc(WmsInventory::getUpdateTime);
        return TableDataInfo.build(inventoryMapper.selectPage(page, qw));
    }
}

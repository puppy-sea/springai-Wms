package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsWarehouse;
import org.dromara.wms.mapper.WmsWarehouseMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/warehouse")
public class WmsWarehouseController {
    private final WmsWarehouseMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsWarehouse> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String warehouseName, @RequestParam(required = false) Integer status) {
        Page<WmsWarehouse> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsWarehouse> w = new LambdaQueryWrapper<>();
        if (warehouseName != null && !warehouseName.isEmpty()) w.like(WmsWarehouse::getWarehouseName, warehouseName);
        if (status != null) w.eq(WmsWarehouse::getStatus, status);
        w.orderByDesc(WmsWarehouse::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsWarehouse>> all() {
        return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsWarehouse>().eq(WmsWarehouse::getStatus, 1)));
    }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsWarehouse entity) {
        if (entity.getStatus() == null) entity.setStatus(1);
        if (entity.getWarehouseCode() == null || entity.getWarehouseCode().isEmpty()) entity.setWarehouseCode("WH" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr()); mapper.insert(entity);
        return R.ok(entity.getId());
    }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsWarehouse entity) {
        mapper.updateById(entity);
        return R.ok("更新成功");
    }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) {
        mapper.deleteById(id);
        return R.ok("删除成功");
    }
}

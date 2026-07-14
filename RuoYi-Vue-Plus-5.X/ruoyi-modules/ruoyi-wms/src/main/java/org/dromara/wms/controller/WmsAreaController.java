package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsArea;
import org.dromara.wms.mapper.WmsAreaMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/area")
public class WmsAreaController {
    private final WmsAreaMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsArea> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String areaName, @RequestParam(required = false) Long warehouseId, @RequestParam(required = false) Integer status) {
        Page<WmsArea> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsArea> w = new LambdaQueryWrapper<>();
        if (areaName != null && !areaName.isEmpty()) w.like(WmsArea::getAreaName, areaName);
        if (warehouseId != null) w.eq(WmsArea::getWarehouseId, warehouseId);
        if (status != null) w.eq(WmsArea::getStatus, status);
        w.orderByDesc(WmsArea::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsArea>> all() { return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsArea>().eq(WmsArea::getStatus, 1))); }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsArea entity) { if (entity.getAreaCode() == null || entity.getAreaCode().isEmpty()) entity.setAreaCode("AR" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr()); mapper.insert(entity); return R.ok(entity.getId()); }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsArea entity) { mapper.updateById(entity); return R.ok("更新成功"); }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) { mapper.deleteById(id); return R.ok("删除成功"); }
}

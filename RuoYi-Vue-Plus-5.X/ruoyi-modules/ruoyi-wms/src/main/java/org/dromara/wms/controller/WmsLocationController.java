package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsLocation;
import org.dromara.wms.mapper.WmsLocationMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/location")
public class WmsLocationController {
    private final WmsLocationMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsLocation> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String locationCode, @RequestParam(required = false) Long warehouseId, @RequestParam(required = false) Integer status) {
        Page<WmsLocation> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsLocation> w = new LambdaQueryWrapper<>();
        if (locationCode != null && !locationCode.isEmpty()) w.like(WmsLocation::getLocationCode, locationCode);
        if (warehouseId != null) w.eq(WmsLocation::getWarehouseId, warehouseId);
        if (status != null) w.eq(WmsLocation::getStatus, status);
        w.orderByDesc(WmsLocation::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsLocation>> all() { return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsLocation>().eq(WmsLocation::getStatus, 1))); }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsLocation entity) { if (entity.getLocationCode() == null || entity.getLocationCode().isEmpty()) entity.setLocationCode("LC" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr()); mapper.insert(entity); return R.ok(entity.getId()); }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsLocation entity) { mapper.updateById(entity); return R.ok("更新成功"); }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) { mapper.deleteById(id); return R.ok("删除成功"); }
}

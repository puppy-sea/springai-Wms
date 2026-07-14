package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsProductCategory;
import org.dromara.wms.mapper.WmsProductCategoryMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/product-category")
public class WmsProductCategoryController {
    private final WmsProductCategoryMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsProductCategory> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String categoryName, @RequestParam(required = false) Long parentId, @RequestParam(required = false) Integer status) {
        Page<WmsProductCategory> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsProductCategory> w = new LambdaQueryWrapper<>();
        if (categoryName != null && !categoryName.isEmpty()) w.like(WmsProductCategory::getCategoryName, categoryName);
        if (parentId != null) w.eq(WmsProductCategory::getParentId, parentId);
        if (status != null) w.eq(WmsProductCategory::getStatus, status);
        w.orderByDesc(WmsProductCategory::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsProductCategory>> all() { return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsProductCategory>().eq(WmsProductCategory::getStatus, 1))); }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsProductCategory entity) { if (entity.getCategoryCode() == null || entity.getCategoryCode().isEmpty()) entity.setCategoryCode("PC" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr()); mapper.insert(entity); return R.ok(entity.getId()); }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsProductCategory entity) { mapper.updateById(entity); return R.ok("更新成功"); }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) { mapper.deleteById(id); return R.ok("删除成功"); }
}

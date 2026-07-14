package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsProduct;
import org.dromara.wms.mapper.WmsProductMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/product")
public class WmsProductController {
    private final WmsProductMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsProduct> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String productName, @RequestParam(required = false) Long categoryId, @RequestParam(required = false) Integer status) {
        Page<WmsProduct> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsProduct> w = new LambdaQueryWrapper<>();
        if (productName != null && !productName.isEmpty()) w.like(WmsProduct::getProductName, productName);
        if (categoryId != null) w.eq(WmsProduct::getCategoryId, categoryId);
        if (status != null) w.eq(WmsProduct::getStatus, status);
        w.orderByDesc(WmsProduct::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsProduct>> all() { return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsProduct>().eq(WmsProduct::getStatus, 1))); }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsProduct entity) { if (entity.getProductCode() == null || entity.getProductCode().isEmpty()) entity.setProductCode("PR" + cn.hutool.core.util.IdUtil.getSnowflakeNextIdStr()); mapper.insert(entity); return R.ok(entity.getId()); }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsProduct entity) { mapper.updateById(entity); return R.ok("更新成功"); }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) { mapper.deleteById(id); return R.ok("删除成功"); }
}

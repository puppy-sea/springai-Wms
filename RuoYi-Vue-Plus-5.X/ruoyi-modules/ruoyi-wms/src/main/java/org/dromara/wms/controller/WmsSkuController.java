package org.dromara.wms.controller;
import cn.dev33.satoken.annotation.SaCheckLogin;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsSku;
import org.dromara.wms.mapper.WmsSkuMapper;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/sku")
public class WmsSkuController {
    private final WmsSkuMapper mapper;

    @SaCheckLogin @GetMapping("/list")
    public TableDataInfo<WmsSku> list(@RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String skuCode, @RequestParam(required = false) Long productId, @RequestParam(required = false) Integer status) {
        Page<WmsSku> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WmsSku> w = new LambdaQueryWrapper<>();
        if (skuCode != null && !skuCode.isEmpty()) w.like(WmsSku::getSkuCode, skuCode);
        if (productId != null) w.eq(WmsSku::getProductId, productId);
        if (status != null) w.eq(WmsSku::getStatus, status);
        w.orderByDesc(WmsSku::getCreateTime);
        return TableDataInfo.build(mapper.selectPage(page, w));
    }

    @SaCheckLogin @GetMapping("/all")
    public R<List<WmsSku>> all() { return R.ok(mapper.selectList(new LambdaQueryWrapper<WmsSku>().eq(WmsSku::getStatus, 1))); }

    @SaCheckLogin @PostMapping
    public R<Long> create(@RequestBody WmsSku entity) { mapper.insert(entity); return R.ok(entity.getId()); }

    @SaCheckLogin @PutMapping
    public R<String> update(@RequestBody WmsSku entity) { mapper.updateById(entity); return R.ok("更新成功"); }

    @SaCheckLogin @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) { mapper.deleteById(id); return R.ok("删除成功"); }
}

package org.dromara.wms.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.wms.domain.WmsWave;
import org.dromara.wms.domain.WmsWaveOrder;
import org.dromara.wms.mapper.WmsWaveMapper;
import org.dromara.wms.mapper.WmsWaveOrderMapper;
import org.dromara.wms.service.WaveService;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
@RestController
@RequestMapping("/wms/wave")
public class WmsWaveController {

    private final WmsWaveMapper waveMapper;
    private final WmsWaveOrderMapper waveOrderMapper;
    private final WaveService waveService;

    @GetMapping("/list")
    public TableDataInfo<WmsWave> list(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Long warehouseId,
            @RequestParam(required = false) Integer waveStatus) {
        Page<WmsWave> page = new Page<>(pageNum, pageSize);
        var w = new LambdaQueryWrapper<WmsWave>()
            .eq(warehouseId != null, WmsWave::getWarehouseId, warehouseId)
            .eq(waveStatus != null, WmsWave::getWaveStatus, waveStatus)
            .orderByDesc(WmsWave::getCreateTime);
        return TableDataInfo.build(waveMapper.selectPage(page, w));
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        WmsWave wave = waveMapper.selectById(id);
        if (wave == null) return R.fail("波次不存在");
        List<WmsWaveOrder> orders = waveOrderMapper.selectList(
            new LambdaQueryWrapper<WmsWaveOrder>().eq(WmsWaveOrder::getWaveId, id));
        Map<String, Object> data = new HashMap<>();
        data.put("wave", wave);
        data.put("orders", orders);
        return R.ok(data);
    }

    /**
     * 规则引擎创建波次 (主链路拍板)
     */
    @PostMapping("/create-by-rule")
    public R<List<WmsWave>> createByRule(
            @RequestParam Long warehouseId,
            @RequestParam(defaultValue = "20") int maxOrdersPerWave) {
        return R.ok(waveService.createWavesByRule(warehouseId, maxOrdersPerWave));
    }

    /**
     * AI 影子模式: 生成建议波次 (不执行, 只输出建议)
     */
    @PostMapping("/ai-suggestion")
    public R<String> aiSuggestion(@RequestParam Long warehouseId) {
        return R.ok("操作成功", waveService.generateAiSuggestion(warehouseId));
    }

    /**
     * 对比: 规则波次 vs AI建议 (离线评估)
     */
    @PostMapping("/compare")
    public R<Map<String, Object>> compare(
            @RequestParam Long warehouseId,
            @RequestParam(defaultValue = "20") int maxOrdersPerWave) {
        return R.ok(waveService.compareStrategies(warehouseId, maxOrdersPerWave));
    }

    @PutMapping
    public R<String> update(@RequestBody WmsWave wave) {
        waveMapper.updateById(wave);
        return R.ok("更新成功");
    }

    @DeleteMapping("/{id}")
    public R<String> delete(@PathVariable Long id) {
        waveMapper.deleteById(id);
        return R.ok("删除成功");
    }
}

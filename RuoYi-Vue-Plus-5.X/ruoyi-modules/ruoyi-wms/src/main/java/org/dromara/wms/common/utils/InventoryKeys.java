package org.dromara.wms.common.utils;

import cn.hutool.json.JSONUtil;
import org.dromara.wms.redis.dto.ReserveItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 库存 KEYS 标准化工具 (R3 防错配)
 * <p>
 * 将请求 items 按 skuId 全排序, 同时生成 canonical KEYS 与 itemsJson,
 * 保证首次执行与重试使用同一序, 杜绝 Lua 内 KEYS/items 位置错配。
 *
 * @author wms-ai
 */
public final class InventoryKeys {

    /** Redis 可用量 key 前缀 */
    public static final String STOCK_KEY_PREFIX = "stock:sku:";

    private InventoryKeys() {
    }

    /**
     * 按 skuId 排序生成 canonical 序
     */
    public static Canonical build(List<ReserveItem> items) {
        List<ReserveItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing(ReserveItem::getSkuId));
        List<String> keys = new ArrayList<>(sorted.size());
        for (ReserveItem it : sorted) {
            keys.add(STOCK_KEY_PREFIX + it.getSkuId());
        }
        String itemsJson = JSONUtil.toJsonStr(sorted);
        return new Canonical(keys, itemsJson, sorted);
    }

    /**
     * canonical 序结果
     */
    public record Canonical(List<String> keys, String itemsJson, List<ReserveItem> sortedItems) {
    }

}

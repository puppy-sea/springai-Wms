package org.dromara.wms.common.utils;

import cn.hutool.core.util.StrUtil;

/**
 * 结构化日志键值对工具
 * <p>
 * 用法：{@code log.info("reserve ok {} {}", kv("orderId", id), kv("traceId", MDC.get("traceId")))}
 * <p>
 * 注意：SLF4J 按 {@code {}} 占位符匹配参数，消息模板中需为每个 kv 预留一个 {@code {}}，
 * 否则参数会被丢弃。
 *
 * @author wms-ai
 */
public final class LogKv {

    private LogKv() {
    }

    /**
     * 构造日志键值对字符串 {@code key=value}
     */
    public static String kv(String key, Object value) {
        return StrUtil.format("{}={}", key, value);
    }

}

package org.dromara.wms.redis;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.wms.common.utils.LogKv;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * R4 脑裂保护模式 (Redis 主从切换/异常时限流预占)
 * <p>
 * MVP: 手动开关 (管理端点 on/off)。
 * 状态存 Redis (多实例共享), InventoryLuaExecutor.executeReserve 前置检查。
 * 自动检测(锁续约失败率/Lua延迟/主从切换事件)列后续。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class InventoryProtectiveMode {

    private static final String KEY = "wms:protective-mode:on";
    private static final Duration TTL = Duration.ofHours(1);  // 1h 自动过期防忘记关

    /** 开启保护模式 */
    public void enable() {
        RedisUtils.setCacheObject(KEY, "1", TTL);
        log.warn("protective mode ENABLED (manual), kv {}", LogKv.kv("ttl", TTL.getSeconds() + "s"));
    }

    /** 关闭保护模式 */
    public void disable() {
        RedisUtils.deleteObject(KEY);
        log.info("protective mode DISABLED (manual)");
    }

    /** 检查是否开启 */
    public boolean isEnabled() {
        return RedisUtils.hasKey(KEY);
    }
}

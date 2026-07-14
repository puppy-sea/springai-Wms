package org.dromara.wms.statemachine;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsStateConfig;
import org.dromara.wms.mapper.WmsStateConfigMapper;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 状态机引擎 (卡片11)
 * <p>
 * 替代硬编码 if(status==X) throw/update, 改为配置驱动:
 * 1. 启动时加载 wms_state_config 到内存缓存
 * 2. validate(entityType, fromStatus, action) → 返回 toStatus (或抛非法迁移)
 * 3. guard_condition 留扩展(SpEL, MVP 不实现求值)
 * <p>
 * C3 宪法: flow 单向追加 + 此引擎校验 = 可审计的状态流转
 *
 * @author wms-ai
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StateMachineEngine {

    private final WmsStateConfigMapper stateConfigMapper;

    /** 缓存: key = entityType:fromStatus:action → toStatus */
    private final Map<String, Integer> transitionCache = new ConcurrentHashMap<>();

    /** 缓存: key = entityType → 所有合法 fromStatus 列表 */
    private final Map<String, List<Integer>> validFromStatusCache = new ConcurrentHashMap<>();

    /**
     * 初始化: 加载所有状态配置到内存
     */
    public void init() {
        List<WmsStateConfig> configs = stateConfigMapper.selectList(
            new LambdaQueryWrapper<WmsStateConfig>().eq(WmsStateConfig::getEnabled, 1));
        transitionCache.clear();
        validFromStatusCache.clear();
        for (WmsStateConfig config : configs) {
            String key = buildKey(config.getEntityType(), config.getFromStatus(), config.getAction());
            transitionCache.put(key, config.getToStatus());
            validFromStatusCache.computeIfAbsent(config.getEntityType(), k -> new java.util.ArrayList<>())
                .add(config.getFromStatus());
        }
        log.info("state machine engine init, kv {} ", LogKv.kv("transitions", transitionCache.size()));
    }

    /**
     * 校验状态迁移是否合法, 返回目标状态
     *
     * @param entityType 实体类型 (RESERVATION/OUTBOUND_ORDER/DIFF_ORDER/WAVE)
     * @param fromStatus 当前状态
     * @param action     触发动作
     * @return 目标状态
     * @throws ServiceException 非法迁移
     */
    public int validate(String entityType, int fromStatus, String action) {
        String key = buildKey(entityType, fromStatus, action);
        Integer toStatus = transitionCache.get(key);
        if (toStatus == null) {
            throw new ServiceException(String.format(
                "非法状态迁移: entity=%s from=%d action=%s (无此配置, 可能是并发冲突或状态已变)",
                entityType, fromStatus, action));
        }
        log.debug("state transition ok, kv {} {} {}",
            LogKv.kv("entity", entityType),
            LogKv.kv("from", fromStatus),
            LogKv.kv("to", toStatus));
        return toStatus;
    }

    /**
     * 检查某状态是否是该实体的合法"源状态"(用于 CAS WHERE status=?)
     */
    public boolean isValidFromStatus(String entityType, int status) {
        List<Integer> valid = validFromStatusCache.get(entityType);
        return valid != null && valid.contains(status);
    }

    /**
     * 查询某实体的所有合法迁移
     */
    public List<WmsStateConfig> getTransitions(String entityType) {
        return stateConfigMapper.selectList(
            new LambdaQueryWrapper<WmsStateConfig>()
                .eq(WmsStateConfig::getEntityType, entityType)
                .eq(WmsStateConfig::getEnabled, 1)
                .orderByAsc(WmsStateConfig::getFromStatus));
    }

    private String buildKey(String entityType, int fromStatus, String action) {
        return entityType + ":" + fromStatus + ":" + action;
    }
}

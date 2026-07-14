package org.dromara.wms.redis;

import cn.hutool.core.io.IoUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.wms.common.exception.ReservationErrorCode;
import org.dromara.wms.common.exception.WmsExceptions;
import org.dromara.wms.redis.dto.ReleaseLuaResult;
import org.dromara.wms.redis.dto.ReserveLuaResult;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 库存 Lua 脚本执行器
 * <p>
 * 基于 {@link RedissonClient} 的 {@link RScript} 执行, 与 Lock4j 同客户端 (宪法 C1)。
 * 启动时预加载 script sha (EVALSHA), 失败回退 EVAL。
 * 禁用 RedisTemplate (编码规范拍板)。
 *
 * @author wms-ai
 */
@Slf4j
@Component
public class InventoryLuaExecutor {

    private static final String RESERVE_LUA_PATH = "lua/reserve.lua";
    private static final String RELEASE_LUA_PATH = "lua/release.lua";
    private static final String INBOUND_LUA_PATH = "lua/inbound.lua";

    private final RedissonClient redissonClient;
    private final InventoryProtectiveMode protectiveMode;

    private RScript script;
    private String reserveSha;
    private String releaseSha;
    private String inboundSha;
    private String reserveScript;
    private String releaseScript;
    private String inboundScript;

    public InventoryLuaExecutor(RedissonClient redissonClient, InventoryProtectiveMode protectiveMode) {
        this.redissonClient = redissonClient;
        this.protectiveMode = protectiveMode;  // nullable (tests pass null)
    }

    @PostConstruct
    public void init() {
        this.script = redissonClient.getScript(StringCodec.INSTANCE);
        this.reserveScript = loadClasspath(RESERVE_LUA_PATH);
        this.releaseScript = loadClasspath(RELEASE_LUA_PATH);
        this.inboundScript = loadClasspath(INBOUND_LUA_PATH);
        this.reserveSha = script.scriptLoad(reserveScript);
        this.releaseSha = script.scriptLoad(releaseScript);
        this.inboundSha = script.scriptLoad(inboundScript);
        log.info("wms lua scripts loaded, kv {} {} {}", kv("reserveSha", reserveSha), kv("releaseSha", releaseSha), kv("inboundSha", inboundSha));
    }

    /** 供 inbound service best-effort 回滚用 */
    public RedissonClient getRedissonClient() {
        return redissonClient;
    }

    /**
     * 入库: Redis available INCRBY (原子增加, 无超卖风险)
     */
    public ReserveLuaResult executeInbound(List<String> keys, String orderId, String itemsJson) {
        String json = evalSha(inboundSha, inboundScript, keys, orderId, itemsJson);
        log.info("inbound lua raw result, kv {} {} {}", kv("orderId", orderId), kv("json", json), kv("keys", keys));
        ReserveLuaResult result = JSONUtil.toBean(json, ReserveLuaResult.class);
        if (result == null || result.getCode() == null || result.getCode() != 0) {
            log.error("inbound lua FAIL, json={}, result={}, code={}",
                json, result, result != null ? result.getCode() : "null");
            throw WmsExceptions.raise(ReservationErrorCode.LUA_EXEC_FAIL,
                "inbound lua fail: " + json);
        }
        return result;
    }

    /**
     * 读取一批 SKU 的当前 Redis available (供 flow 记录 before/after 真值, A2 修复)
     */
    public java.util.Map<Long, Integer> readAvailable(java.util.List<Long> skuIds) {
        java.util.Map<Long, Integer> map = new java.util.HashMap<>();
        for (Long skuId : skuIds) {
            Object raw = redissonClient.getBucket("stock:sku:" + skuId, StringCodec.INSTANCE).get();
            map.put(skuId, (raw == null) ? 0 : Integer.parseInt(raw.toString()));
        }
        return map;
    }

    /**
     * 执行预占脚本
     *
     * @param keys          canonical KEYS (InventoryKeys 生成, 已按 skuId 排序)
     * @param reservationId 预占单号
     * @param idempotentKey 幂等键
     * @param expireAt      预占过期秒级时间戳, 0 表示不设 TTL
     * @param itemsJson     canonical itemsJson
     * @param ownerToken    A3 fencing: 当前实例 owner (null 则跳过 fencing 校验)
     */
    public ReserveLuaResult executeReserve(List<String> keys, String reservationId,
                                           String idempotentKey, long expireAt, String itemsJson, String ownerToken) {
        // R4 脑裂保护模式: 开启时拒绝新预占 (protectiveMode 可为 null, 测试环境跳过)
        if (protectiveMode != null && protectiveMode.isEnabled()) {
            throw WmsExceptions.raise(ReservationErrorCode.PROTECTIVE_MODE_ON, "protective mode enabled, retry later");
        }
        // null ownerToken -> "" (Redisson 无法编码 null ARGV; Lua 内 "" 视为跳过 fencing)
        String token = ownerToken == null ? "" : ownerToken;
        String json = evalSha(reserveSha, reserveScript, keys,
            reservationId, idempotentKey, String.valueOf(expireAt), itemsJson, token);
        ReserveLuaResult result = JSONUtil.toBean(json, ReserveLuaResult.class);
        assertReserveResult(result, reservationId);
        return result;
    }

    /**
     * 执行释放回加脚本 (仅 CAS affected=1 或 R1 补偿 Job 调用)
     */
    public ReleaseLuaResult executeRelease(List<String> keys, String reservationId, String itemsJson) {
        String json = evalSha(releaseSha, releaseScript, keys, reservationId, itemsJson);
        ReleaseLuaResult result = JSONUtil.toBean(json, ReleaseLuaResult.class);
        if (result == null || (result.getCode() != null && result.getCode() != 0)) {
            throw WmsExceptions.raise(ReservationErrorCode.LUA_EXEC_FAIL,
                StrUtil.format("release lua fail reservationId={} result={}", reservationId, json));
        }
        return result;
    }

    private String evalSha(String sha, String scriptText, List<String> keys, String... args) {
        List<Object> keyList = new ArrayList<>(keys);
        try {
            return script.evalSha(RScript.Mode.READ_WRITE, sha, RScript.ReturnType.VALUE, keyList, (Object[]) args);
        } catch (Exception e) {
            log.warn("wms lua EVALSHA fail, fallback EVAL, kv {} err {}", kv("sha", sha), e.getMessage());
            // sha 失效(主从切换/脚本清除)时回退 EVAL, 并重新载入 sha
            try {
                String result = script.eval(RScript.Mode.READ_WRITE, scriptText, RScript.ReturnType.VALUE, keyList, (Object[]) args);
                this.refreshSha(scriptText, sha);
                return result;
            } catch (Exception ex) {
                throw new ServiceException("库存脚本执行失败: " + ex.getMessage());
            }
        }
    }

    private void refreshSha(String scriptText, String oldSha) {
        try {
            String newSha = script.scriptLoad(scriptText);
            if (reserveScript.equals(scriptText)) {
                reserveSha = newSha;
            } else if (releaseScript.equals(scriptText)) {
                releaseSha = newSha;
            }
        } catch (Exception ignored) {
            log.warn("wms lua refreshSha fail for old {}", oldSha);
        }
    }

    private void assertReserveResult(ReserveLuaResult result, String reservationId) {
        if (result == null || result.getCode() == null) {
            throw WmsExceptions.raise(ReservationErrorCode.LUA_EXEC_FAIL, "reserve lua null result " + reservationId);
        }
        int code = result.getCode();
        if (code == 0) {
            return;
        }
        if (code == 1) {
            throw WmsExceptions.raise(ReservationErrorCode.STOCK_INSUFFICIENT,
                StrUtil.format("sku={} need={} have={}",
                    result.getInsufficient() == null ? "?" : result.getInsufficient().getSkuId(),
                    result.getInsufficient() == null ? "?" : result.getInsufficient().getNeed(),
                    result.getInsufficient() == null ? "?" : result.getInsufficient().getHave()));
        }
        if (code == 2) {
            throw WmsExceptions.raise(ReservationErrorCode.KEYS_ORDER_MISMATCH,
                StrUtil.format("i={} expected={} got={}", result.getI(), result.getExpected(), result.getGot()));
        }
        if (code == 3) {
            // A3 fencing 失败: 被接管, 不扣减, 调用方重试
            throw WmsExceptions.raise(ReservationErrorCode.PROCESSING_IN_PROGRESS,
                "fencing failed, owner taken over");
        }
        throw WmsExceptions.raise(ReservationErrorCode.LUA_EXEC_FAIL, "reserve lua unknown code " + code);
    }

    private String loadClasspath(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return IoUtil.read(in, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("加载 lua 脚本失败: " + path, e);
        }
    }

    private static String kv(String k, Object v) {
        return k + "=" + v;
    }

}

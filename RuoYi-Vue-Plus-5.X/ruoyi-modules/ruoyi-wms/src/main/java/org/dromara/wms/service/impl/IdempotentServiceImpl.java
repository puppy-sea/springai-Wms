package org.dromara.wms.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.wms.common.utils.LogKv;
import org.dromara.wms.domain.WmsIdempotentLog;
import org.dromara.wms.mapper.WmsIdempotentLogMapper;
import org.dromara.wms.service.IdempotentService;
import org.dromara.wms.service.dto.AcquireResult;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Date;

/**
 * 幂等服务实现
 *
 * @author wms-ai
 */
@Slf4j
@Service
public class IdempotentServiceImpl implements IdempotentService {

    /** 处理状态: 0初始化 1处理中 2处理成功 3处理失败 */
    private static final int STATUS_PROCESSING = 1;
    private static final int STATUS_SUCCESS = 2;
    private static final int STATUS_FAIL = 3;

    /** 默认处理超时窗口(秒), 超时后可被接管; v3: 120s 覆盖业务最大执行时间 */
    private static final long DEFAULT_PROCESSING_TTL_SEC = 120L;
    private static final int OWNER_KEY_RETRY = 3;

    /** 本实例唯一标识 (R2 owner_instance) */
    private final String ownerInstance = IdUtil.fastSimpleUUID();

    private final WmsIdempotentLogMapper idempotentLogMapper;
    private final RedissonClient redissonClient;

    public IdempotentServiceImpl(WmsIdempotentLogMapper idempotentLogMapper, RedissonClient redissonClient) {
        this.idempotentLogMapper = idempotentLogMapper;
        this.redissonClient = redissonClient;
    }

    /** A3 fencing: Redis owner key (reserve.lua 原子校验, 防 TOCTOU) */
    private static String ownerRedisKey(String idempotentKey) {
        return "idem:" + idempotentKey + ":owner";
    }

    /** v3: setOwnerRedis 重试(防 DB claim 成功但 Redis 写失败留脏态) */
    private void setOwnerRedis(String idempotentKey) {
        RuntimeException last = null;
        for (int i = 0; i < OWNER_KEY_RETRY; i++) {
            try {
                RBucket<String> bucket = redissonClient.getBucket(ownerRedisKey(idempotentKey), StringCodec.INSTANCE);
                bucket.set(ownerInstance, Duration.ofSeconds(DEFAULT_PROCESSING_TTL_SEC));
                return;
            } catch (RuntimeException e) {
                last = e;
                log.warn("setOwnerRedis retry {}/{} fail, kv {} err {}", i + 1, OWNER_KEY_RETRY,
                    LogKv.kv("key", idempotentKey), e.getMessage());
            }
        }
        // 重试全败: 抛出, DB 记录留 PROCESSING, 120s 后被接管自愈(新 owner 重写 owner key)
        throw new org.dromara.common.core.exception.ServiceException("Redis owner key 写入失败, 将由超时接管自愈: " + last.getMessage());
    }

    private void deleteOwnerRedis(String idempotentKey) {
        redissonClient.getBucket(ownerRedisKey(idempotentKey), StringCodec.INSTANCE).delete();
    }

    @Override
    public String getOwnerInstance() {
        return ownerInstance;
    }

    @Override
    public AcquireResult tryAcquire(String idempotentKey, String bizNo, String bizType) {
        Date now = new Date();
        Date expireAt = new Date(now.getTime() + DEFAULT_PROCESSING_TTL_SEC * 1000L);

        WmsIdempotentLog record = new WmsIdempotentLog();
        record.setIdempotentKey(idempotentKey);
        record.setBizNo(bizNo);
        record.setBizType(bizType);
        record.setProcessStatus(STATUS_PROCESSING);
        record.setProcessingExpireAt(expireAt);
        record.setOwnerInstance(ownerInstance);
        record.setHeartbeatAt(now);

        try {
            // INSERT 命中 uk_idempotent_key UNIQUE → 抛 DuplicateKeyException
            idempotentLogMapper.insert(record);
            setOwnerRedis(idempotentKey);
            log.info("idempotent FIRST, kv {} {}", LogKv.kv("key", idempotentKey), LogKv.kv("traceId", MDC.get("traceId")));
            return AcquireResult.of(AcquireResult.FIRST);
        } catch (DuplicateKeyException e) {
            // 已有记录, 走双检
            return handleExisting(idempotentKey, now, expireAt);
        }
    }

    private AcquireResult handleExisting(String idempotentKey, Date now, Date newExpireAt) {
        WmsIdempotentLog existing = load(idempotentKey);
        if (existing == null) {
            // 极端: INSERT 冲突但 SELECT 不到(并发删除等), 允许重试
            log.warn("idempotent existing null after dup, kv {}", LogKv.kv("key", idempotentKey));
            return AcquireResult.of(AcquireResult.PROCESSING);
        }
        Integer status = existing.getProcessStatus();
        if (status != null && status == STATUS_PROCESSING) {
            // 处理中: 判断是否超时可接管
            if (existing.getProcessingExpireAt() != null && now.getTime() > existing.getProcessingExpireAt().getTime()) {
                String oldOwner = existing.getOwnerInstance();
                int affected = idempotentLogMapper.casTakeover(idempotentKey, oldOwner, ownerInstance, newExpireAt, now);
                if (affected == 1) {
                    setOwnerRedis(idempotentKey);  // 覆盖旧 owner (A3 fencing)
                    log.info("idempotent TAKEOVER, kv {} {}", LogKv.kv("key", idempotentKey), LogKv.kv("oldOwner", oldOwner));
                    return AcquireResult.of(AcquireResult.TAKEOVER);
                }
                log.info("idempotent TAKEOVER_FAILED, kv {}", LogKv.kv("key", idempotentKey));
                return AcquireResult.of(AcquireResult.TAKEOVER_FAILED);
            }
            return AcquireResult.of(AcquireResult.PROCESSING);
        }
        // SUCCESS / FAIL → 原样回放
        return AcquireResult.existing(existing);
    }

    @Override
    public WmsIdempotentLog load(String idempotentKey) {
        if (StrUtil.isBlank(idempotentKey)) {
            return null;
        }
        // 原生 selectById 走主键, 这里按 idempotent_key 查; 用 BaseMapper selectOne + QueryWrapper
        return idempotentLogMapper.selectOne(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WmsIdempotentLog>()
                .eq(WmsIdempotentLog::getIdempotentKey, idempotentKey)
        );
    }

    @Override
    public boolean verifyOwnership(String idempotentKey) {
        WmsIdempotentLog log = load(idempotentKey);
        return log != null
            && Integer.valueOf(STATUS_PROCESSING).equals(log.getProcessStatus())
            && ownerInstance.equals(log.getOwnerInstance());
    }

    @Override
    public void heartbeat(String idempotentKey) {
        Date now = new Date();
        Date newExpire = new Date(now.getTime() + DEFAULT_PROCESSING_TTL_SEC * 1000L);
        idempotentLogMapper.heartbeat(idempotentKey, ownerInstance, now, newExpire);
        // v4: owner key 续期 best-effort (失败只告警不抛, 防止在 Lua 成功后、DB 落库前抛异常导致 Redis 已扣无回滚孤儿)
        try {
            setOwnerRedis(idempotentKey);
        } catch (RuntimeException e) {
            log.warn("heartbeat owner key renewal fail (best-effort, TTL may expire), kv {} err {}",
                LogKv.kv("key", idempotentKey), e.getMessage());
        }
    }

    @Override
    public void markSuccess(String idempotentKey, String resultCode, String resultMsg, String canonicalItems) {
        idempotentLogMapper.updateResult(idempotentKey, STATUS_SUCCESS, resultCode, resultMsg, canonicalItems, new Date());
        deleteOwnerRedis(idempotentKey);
    }

    @Override
    public void markFail(String idempotentKey, String resultCode, String resultMsg) {
        idempotentLogMapper.updateResult(idempotentKey, STATUS_FAIL, resultCode, resultMsg, null, new Date());
        deleteOwnerRedis(idempotentKey);
    }

}

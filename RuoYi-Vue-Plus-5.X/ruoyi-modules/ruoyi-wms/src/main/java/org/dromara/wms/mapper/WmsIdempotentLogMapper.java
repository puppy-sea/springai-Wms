package org.dromara.wms.mapper;

import org.apache.ibatis.annotations.Param;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.wms.domain.WmsIdempotentLog;

import java.util.Date;
import java.util.List;

/**
 * 幂等日志 Mapper
 * <p>
 * INSERT 命中 uk_idempotent_key UNIQUE 冲突由 Service 捕获 DuplicateKeyException。
 *
 * @author wms-ai
 */
public interface WmsIdempotentLogMapper extends BaseMapperPlus<WmsIdempotentLog, WmsIdempotentLog> {

    /**
     * 落结果 (聚焦 update, 避免 updateById 清空字段)
     */
    int updateResult(@Param("idempotentKey") String idempotentKey,
                     @Param("processStatus") Integer processStatus,
                     @Param("resultCode") String resultCode,
                     @Param("resultMsg") String resultMsg,
                     @Param("canonicalItems") String canonicalItems,
                     @Param("processTime") java.util.Date processTime);

    /**
     * R2 接管: 超时抢占 PROCESSING 记录 (编排逻辑 Handoff-3)
     * <p>
     * UPDATE ... SET owner_instance=#{newOwner}, processing_expire_at=#{newExpireAt}, heartbeat_at=#{heartbeatAt}
     * WHERE idempotent_key=#{idempotentKey} AND process_status=1 AND owner_instance=#{oldOwner}
     *
     * @return affected rows, 1=抢占成功
     */
    int casTakeover(@Param("idempotentKey") String idempotentKey,
                    @Param("oldOwner") String oldOwner,
                    @Param("newOwner") String newOwner,
                    @Param("newExpireAt") java.util.Date newExpireAt,
                    @Param("heartbeatAt") java.util.Date heartbeatAt);

    /**
     * 心跳续期 (R2)
     */
    int heartbeat(@Param("idempotentKey") String idempotentKey,
                  @Param("owner") String owner,
                  @Param("heartbeatAt") Date heartbeatAt,
                  @Param("newExpireAt") Date newExpireAt);

    /**
     * R2 兜底扫表: PROCESSING 且超时(过期 + 宽限)
     */
    List<WmsIdempotentLog> selectExpiredProcessing(@Param("expireBefore") Date expireBefore, @Param("limit") int limit);

    /**
     * R2 兜底: CAS process_status 1->3(FAIL) + result_code=TIMEOUT
     */
    int casMarkTimeoutFail(@Param("idempotentKey") String idempotentKey);

}

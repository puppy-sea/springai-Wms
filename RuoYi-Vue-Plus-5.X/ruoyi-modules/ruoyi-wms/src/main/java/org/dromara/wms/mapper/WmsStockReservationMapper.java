package org.dromara.wms.mapper;

import org.apache.ibatis.annotations.Param;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.wms.domain.WmsStockReservation;

import java.util.Date;
import java.util.List;

/**
 * 库存预占 Mapper
 *
 * @author wms-ai
 */
public interface WmsStockReservationMapper extends BaseMapperPlus<WmsStockReservation, WmsStockReservation> {

    /**
     * 行级 CAS 状态迁移 (S16)
     */
    int casUpdateStatus(@Param("id") Long id,
                        @Param("fromStatus") Integer fromStatus,
                        @Param("toStatus") Integer toStatus,
                        @Param("version") Integer version,
                        @Param("lastOp") String lastOp,
                        @Param("confirmTime") Date confirmTime,
                        @Param("releaseTime") Date releaseTime);

    /**
     * R1 补偿: CAS revert_applied 0->1 (仅对已释放单), 成功才可调 Lua 回加(防重复 INCRBY)
     */
    int casMarkRevertApplied(@Param("id") Long id);

    /**
     * TTL 释放扫表: PENDING 且 expire_time < now
     */
    List<WmsStockReservation> selectPendingExpired(@Param("now") Date now, @Param("limit") int limit);

}

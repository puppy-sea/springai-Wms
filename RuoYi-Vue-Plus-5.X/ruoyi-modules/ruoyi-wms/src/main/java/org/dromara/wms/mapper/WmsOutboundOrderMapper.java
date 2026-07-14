package org.dromara.wms.mapper;

import org.apache.ibatis.annotations.Param;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.wms.domain.WmsOutboundOrder;

/**
 * 出库单 Mapper
 *
 * @author wms-ai
 */
public interface WmsOutboundOrderMapper extends BaseMapperPlus<WmsOutboundOrder, WmsOutboundOrder> {

    /**
     * 订单级 CAS 状态迁移 (S16 confirm vs TTL-release 在订单级竞争)
     * <p>
     * UPDATE ... SET order_status=#{toStatus}, version=version+1
     * WHERE id=#{id} AND order_status=#{fromStatus} AND version=#{version}
     *
     * @return affected rows
     */
    int casUpdateOrderStatus(@Param("id") Long id,
                             @Param("fromStatus") Integer fromStatus,
                             @Param("toStatus") Integer toStatus,
                             @Param("version") Integer version);

}

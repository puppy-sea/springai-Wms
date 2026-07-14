package org.dromara.wms.service;
import org.dromara.wms.domain.bo.InboundOrderCreateBo;
import org.dromara.wms.domain.vo.InboundOrderVo;

public interface WmsInboundOrderService {
    Long create(InboundOrderCreateBo bo);
    InboundOrderVo detail(Long id);
    void receive(Long orderId, String businessNo);
    void putaway(Long orderId, Long itemId, Long locationId);
}

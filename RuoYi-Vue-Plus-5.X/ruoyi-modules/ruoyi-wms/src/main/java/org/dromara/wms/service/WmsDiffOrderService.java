package org.dromara.wms.service;

import org.dromara.wms.domain.WmsDiffOrder;

public interface WmsDiffOrderService {
    WmsDiffOrder reportShortPick(Long reservationId, Integer shortageQty, String diffType);
    void processLoss(Long diffId);
    void processRestock(Long diffId);
}

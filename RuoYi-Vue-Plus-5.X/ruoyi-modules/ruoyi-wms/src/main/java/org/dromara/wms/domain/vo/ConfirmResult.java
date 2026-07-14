package org.dromara.wms.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 出库确认结果
 *
 * @author wms-ai
 */
@Data
public class ConfirmResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long orderId;
    private List<String> flowIds;
    private List<Long> confirmedReservationIds;
}

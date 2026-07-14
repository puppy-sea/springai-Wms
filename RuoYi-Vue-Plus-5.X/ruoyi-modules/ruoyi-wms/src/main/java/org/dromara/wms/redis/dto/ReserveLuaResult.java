package org.dromara.wms.redis.dto;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * reserve.lua 返回结果
 * <p>
 * 与 reserve.lua 返回的 camelCase JSON 一一对应。
 *
 * @author wms-ai
 */
@Data
public class ReserveLuaResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 0=成功 1=STOCK_INSUFFICIENT 2=KEYS_ORDER_MISMATCH
     */
    private Integer code;

    private String err;

    private Integer i;

    private String expected;

    private String got;

    private String reservationId;

    private String flowId;

    private List<Item> items;

    private Insufficient insufficient;

    @Data
    public static class Item implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private String skuId;
        private Integer before;
        private Integer after;
        private Integer qty;
    }

    @Data
    public static class Insufficient implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private String skuId;
        private Integer need;
        private Integer have;
    }

}

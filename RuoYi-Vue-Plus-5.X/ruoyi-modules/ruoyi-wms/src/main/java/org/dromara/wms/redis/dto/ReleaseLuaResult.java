package org.dromara.wms.redis.dto;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * release.lua 返回结果
 *
 * @author wms-ai
 */
@Data
public class ReleaseLuaResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Integer code;

    private String err;

    private Integer i;

    private String reservationId;

    /** A1 幂等: 是否已回加过(命中 SETNX 标记, 本次未 INCRBY) */
    private Boolean alreadyReverted;

    private List<Item> items;

    @Data
    public static class Item implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;
        private String skuId;
        private Integer qty;
        private Integer after;
    }

}

package org.dromara.wms.service.dto;

import lombok.Data;
import org.dromara.wms.domain.WmsIdempotentLog;

import java.io.Serial;
import java.io.Serializable;

/**
 * 幂等 acquire 结果
 *
 * @author wms-ai
 */
@Data
public class AcquireResult implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 首次插入成功, 调用方继续执行业务
     */
    public static final String FIRST = "FIRST";
    /**
     * 旧 PROCESSING 超时, 本实例抢占成功, 调用方继续执行业务
     */
    public static final String TAKEOVER = "TAKEOVER";
    /**
     * 已有完成记录(DONE_SUCCESS/DONE_FAIL), 调用方应原样回放
     */
    public static final String EXISTING = "EXISTING";
    /**
     * 处理中且未过期, 调用方稍后重试
     */
    public static final String PROCESSING = "PROCESSING";
    /**
     * 抢占失败(已被他人接管), 调用方稍后重试
     */
    public static final String TAKEOVER_FAILED = "TAKEOVER_FAILED";

    private String state;

    /**
     * EXISTING 时携带首次结果(供原样回放), 其它状态可能为 null
     */
    private WmsIdempotentLog existing;

    public static AcquireResult of(String state) {
        AcquireResult r = new AcquireResult();
        r.state = state;
        return r;
    }

    public static AcquireResult existing(WmsIdempotentLog log) {
        AcquireResult r = new AcquireResult();
        r.state = EXISTING;
        r.existing = log;
        return r;
    }

    public boolean shouldRunBusiness() {
        return FIRST.equals(state) || TAKEOVER.equals(state);
    }
}

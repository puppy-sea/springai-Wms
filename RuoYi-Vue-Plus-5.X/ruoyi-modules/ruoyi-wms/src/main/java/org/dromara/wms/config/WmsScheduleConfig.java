package org.dromara.wms.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * WMS 调度基座
 * <p>
 * MVP 用 Spring @Scheduled (单节点); 生产可迁 SnailJob (TODO H4 评估)。
 *
 * @author wms-ai
 */
@Configuration
@EnableScheduling
public class WmsScheduleConfig {
}

-- WMS 波次管理 DDL
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `wms_wave` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `wave_no` varchar(64) NOT NULL COMMENT '波次号',
  `wave_name` varchar(128) DEFAULT NULL COMMENT '波次名称',
  `warehouse_id` bigint NOT NULL COMMENT '仓库ID',
  `wave_status` tinyint NOT NULL DEFAULT 0 COMMENT '0待执行 1执行中 2已完成 3已取消',
  `order_count` int NOT NULL DEFAULT 0 COMMENT '订单数',
  `total_qty` int NOT NULL DEFAULT 0 COMMENT '总数量',
  `strategy` varchar(32) DEFAULT 'RULE' COMMENT '分组策略 RULE规则/AI_SHADOW影子',
  `ai_suggestion` text COMMENT 'AI建议波次方案JSON(影子模式, 不执行)',
  `remark` varchar(500) DEFAULT NULL,
  `create_by` bigint DEFAULT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_by` bigint DEFAULT NULL,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted` tinyint NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE INDEX `uk_wave_no`(`wave_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='波次表';

CREATE TABLE IF NOT EXISTS `wms_wave_order` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `wave_id` bigint NOT NULL COMMENT '波次ID',
  `order_id` bigint NOT NULL COMMENT '出库单ID',
  `order_no` varchar(64) NOT NULL COMMENT '出库单号',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  INDEX `idx_wave_id`(`wave_id`),
  INDEX `idx_order_id`(`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='波次-订单关联表';

-- ============================================================
-- WMS-AI v2.0 设计补丁 SQL (幂等版, 可重复执行)
-- 日期：2026-07-08
-- 适用库：monitor-admin @ localhost:13306 (MySQL 8.3)
-- 说明：原 wms_v2_patch.sql 非幂等, 重复执行会报 1060 Duplicate column。
--       本脚本用 INFORMATION_SCHEMA 检查, 缺列才加、缺索引才建、表不存在才建。
--       无论之前执行到哪一步, 重跑本脚本都不会报错。
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- 删除可能残留的旧存储过程
DROP PROCEDURE IF EXISTS wms_add_col_if_missing;
DROP PROCEDURE IF EXISTS wms_add_idx_if_missing;

-- ============================================================
-- 幂等辅助: 加列(若不存在)
-- ============================================================
DELIMITER //
CREATE PROCEDURE wms_add_col_if_missing(IN p_tbl VARCHAR(64), IN p_col VARCHAR(64), IN p_defn TEXT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_tbl AND COLUMN_NAME = p_col
    ) THEN
        SET @s = CONCAT('ALTER TABLE `', p_tbl, '` ADD COLUMN ', p_defn);
        PREPARE stmt FROM @s;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END //
DELIMITER ;

-- ============================================================
-- 幂等辅助: 加索引(若不存在)
-- ============================================================
DELIMITER //
CREATE PROCEDURE wms_add_idx_if_missing(IN p_tbl VARCHAR(64), IN p_idx VARCHAR(64), IN p_cols TEXT, IN p_unique TINYINT)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_tbl AND INDEX_NAME = p_idx
    ) THEN
        IF p_unique = 1 THEN
            SET @s = CONCAT('ALTER TABLE `', p_tbl, '` ADD UNIQUE INDEX `', p_idx, '` (', p_cols, ') USING BTREE');
        ELSE
            SET @s = CONCAT('ALTER TABLE `', p_tbl, '` ADD INDEX `', p_idx, '` (', p_cols, ') USING BTREE');
        END IF;
        PREPARE stmt FROM @s;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END //
DELIMITER ;

-- ============================================================
-- 1. wms_stock_reservation 补列 + 索引
-- ============================================================
CALL wms_add_col_if_missing('wms_stock_reservation', 'version', '`version` int(0) NOT NULL DEFAULT 0 COMMENT ''乐观锁版本号(S16 CAS)'' AFTER `reservation_status`');
CALL wms_add_col_if_missing('wms_stock_reservation', 'revert_applied', '`revert_applied` tinyint(0) NOT NULL DEFAULT 0 COMMENT ''释放回加是否已应用 0否 1是(R1)'' AFTER `release_time`');
CALL wms_add_col_if_missing('wms_stock_reservation', 'release_event_id', '`release_event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT ''释放补偿事件ID(R1)'' AFTER `revert_applied`');
CALL wms_add_col_if_missing('wms_stock_reservation', 'last_op', '`last_op` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT ''最后操作类型 PREEMPT/CONFIRM/RELEASE/SHORT_PICK(H1)'' AFTER `release_event_id`');
CALL wms_add_idx_if_missing('wms_stock_reservation', 'uk_reservation_no', '`reservation_no`', 1);
CALL wms_add_idx_if_missing('wms_stock_reservation', 'idx_order_id', '`order_id`', 0);
CALL wms_add_idx_if_missing('wms_stock_reservation', 'idx_idempotent_key', '`idempotent_key`', 0);
CALL wms_add_idx_if_missing('wms_stock_reservation', 'idx_expire_status', '`expire_time`, `reservation_status`', 0);

-- ============================================================
-- 2. wms_outbound_order 补 version
-- ============================================================
CALL wms_add_col_if_missing('wms_outbound_order', 'version', '`version` int(0) NOT NULL DEFAULT 0 COMMENT ''乐观锁版本号(订单级CAS)'' AFTER `order_status`');

-- ============================================================
-- 3. wms_idempotent_log 补列 + UNIQUE 索引
-- ============================================================
CALL wms_add_col_if_missing('wms_idempotent_log', 'processing_expire_at', '`processing_expire_at` datetime(0) DEFAULT NULL COMMENT ''处理超时时间(R2 接管判定)'' AFTER `process_status`');
CALL wms_add_col_if_missing('wms_idempotent_log', 'owner_instance', '`owner_instance` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT ''持有实例标识(R2 CAS抢占)'' AFTER `processing_expire_at`');
CALL wms_add_col_if_missing('wms_idempotent_log', 'heartbeat_at', '`heartbeat_at` datetime(0) DEFAULT NULL COMMENT ''心跳续期时间(R2)'' AFTER `owner_instance`');
CALL wms_add_col_if_missing('wms_idempotent_log', 'canonical_items', '`canonical_items` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT ''标准item序列(R3)'' AFTER `heartbeat_at`');
CALL wms_add_idx_if_missing('wms_idempotent_log', 'uk_idempotent_key', '`idempotent_key`', 1);
CALL wms_add_idx_if_missing('wms_idempotent_log', 'idx_process_status_expire', '`process_status`, `processing_expire_at`', 0);

-- ============================================================
-- 4. wms_inventory_flow 补索引
-- ============================================================
CALL wms_add_idx_if_missing('wms_inventory_flow', 'uk_flow_no', '`flow_no`', 1);
CALL wms_add_idx_if_missing('wms_inventory_flow', 'idx_biz_no_biz_type', '`biz_no`, `biz_type`', 0);
CALL wms_add_idx_if_missing('wms_inventory_flow', 'idx_inventory_id', '`inventory_id`', 0);

-- ============================================================
-- 5. wms_inventory_compensate (不存在才建, 非破坏性)
-- ============================================================
CREATE TABLE IF NOT EXISTS `wms_inventory_compensate`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '补偿事件ID(全局唯一, MQ重发复用此ID, R5)',
  `event_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '事件类型 RELEASE_REVERT_PENDING/MQ_RETRY_PENDING',
  `biz_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务键(=幂等键, R5跨系统)',
  `reservation_id` bigint(0) DEFAULT NULL COMMENT '关联预占单ID',
  `order_id` bigint(0) DEFAULT NULL COMMENT '关联出库单ID',
  `payload` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '补偿负载JSON',
  `compensate_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '补偿状态 0待处理 1成功 2重试中 3失败死信',
  `retry_count` int(0) NOT NULL DEFAULT 0 COMMENT '已重试次数',
  `max_retry` int(0) NOT NULL DEFAULT 5 COMMENT '最大重试次数',
  `next_retry_at` datetime(0) DEFAULT NULL COMMENT '下次重试时间',
  `sla_deadline` datetime(0) DEFAULT NULL COMMENT 'SLA截止时间(R1 默认+60s)',
  `last_error` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '最近失败原因',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_event_id`(`event_id`) USING BTREE,
  INDEX `idx_compensate_status_next_retry`(`compensate_status`, `next_retry_at`) USING BTREE,
  INDEX `idx_biz_key`(`biz_key`) USING BTREE,
  INDEX `idx_sla_deadline`(`sla_deadline`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存补偿事件表(R1/S15)' ROW_FORMAT = Dynamic;

-- ============================================================
-- 6. wms_diff_order (不存在才建, 非破坏性)
-- ============================================================
CREATE TABLE IF NOT EXISTS `wms_diff_order`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `diff_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '差异单号',
  `reservation_id` bigint(0) NOT NULL COMMENT '关联预占单ID(reservation仍CONFIRMED不改)',
  `order_id` bigint(0) NOT NULL COMMENT '出库单ID',
  `order_item_id` bigint(0) DEFAULT NULL COMMENT '出库单明细ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `shortage_qty` int(0) NOT NULL COMMENT '短缺数量',
  `diff_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '差异类型 LOSS/RESTOCK',
  `diff_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '差异状态 0待处理 1盘亏中 2可补货中 3盘亏完成 4补货完成',
  `reverse_flow_id` bigint(0) DEFAULT NULL COMMENT '反向流水ID',
  `restock_flow_id` bigint(0) DEFAULT NULL COMMENT '补货流水ID',
  `downstream_event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '下游撤销/补发事件ID(R5)',
  `handle_by` bigint(0) DEFAULT NULL COMMENT '处理人',
  `handle_time` datetime(0) DEFAULT NULL COMMENT '处理时间',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_diff_no`(`diff_no`) USING BTREE,
  INDEX `idx_reservation_id`(`reservation_id`) USING BTREE,
  INDEX `idx_order_id`(`order_id`) USING BTREE,
  INDEX `idx_diff_status`(`diff_status`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '确认后缺货差异单(R6)' ROW_FORMAT = Dynamic;

-- 清理辅助存储过程
DROP PROCEDURE IF EXISTS wms_add_col_if_missing;
DROP PROCEDURE IF EXISTS wms_add_idx_if_missing;

SET FOREIGN_KEY_CHECKS = 1;

-- ============================================================
-- WMS-AI v2.0 设计补丁 SQL（基于 T0-2 模块1 v2.0 红军审查结论）
-- 日期：2026-07-08
-- 适用库：monitor-admin @ localhost:13306 (MySQL 8.3)
-- 前置：已执行 wms.sql（14 张基础表）
--
-- 本脚本内容：
--   1. wms_stock_reservation  补 version/revert_applied/release_event_id/last_op + 索引
--   2. wms_outbound_order      补 version（订单级 CAS 守卫）
--   3. wms_idempotent_log      补 processing_expire_at/owner_instance/heartbeat_at/canonical_items + UNIQUE 索引
--   4. wms_inventory_flow      补 uk_flow_no UNIQUE 索引
--   5. 新建 wms_inventory_compensate（R1 补偿事件表）
--   6. 新建 wms_diff_order（R6 确认后缺货差异单）
--
-- 注意：所有 wms_ 表走非租户隔离（无 tenant_id），
--       必须把下列表名加入 application.yml 的 tenant.excludes：
--       wms_warehouse, wms_area, wms_location, wms_product_category, wms_product,
--       wms_sku, wms_inventory, wms_inventory_detail, wms_inventory_flow,
--       wms_inventory_lock, wms_outbound_order, wms_outbound_order_item,
--       wms_idempotent_log, wms_stock_reservation,
--       wms_inventory_compensate, wms_diff_order
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============================================================
-- 1. wms_stock_reservation 补列 + 索引
-- ============================================================
ALTER TABLE `wms_stock_reservation`
  ADD COLUMN `version` int(0) NOT NULL DEFAULT 0 COMMENT '乐观锁版本号(S16 CAS)' AFTER `reservation_status`,
  ADD COLUMN `revert_applied` tinyint(0) NOT NULL DEFAULT 0 COMMENT '释放回加是否已应用 0否 1是(R1)' AFTER `release_time`,
  ADD COLUMN `release_event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '释放补偿事件ID(R1, 关联wms_inventory_compensate.event_id)' AFTER `revert_applied`,
  ADD COLUMN `last_op` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '最后操作类型 PREEMPT/CONFIRM/RELEASE/SHORT_PICK(H1第三态识别)' AFTER `release_event_id`,
  ADD UNIQUE INDEX `uk_reservation_no`(`reservation_no`) USING BTREE,
  ADD INDEX `idx_order_id`(`order_id`) USING BTREE,
  ADD INDEX `idx_idempotent_key`(`idempotent_key`) USING BTREE,
  ADD INDEX `idx_expire_status`(`expire_time`, `reservation_status`) USING BTREE;

-- ============================================================
-- 2. wms_outbound_order 补 version（订单级 CAS 守卫）
--    S16 confirm vs TTL-release 在订单级竞争：
--    UPDATE ... WHERE id=? AND order_status=2 AND version=?  (2=预占成功)
-- ============================================================
ALTER TABLE `wms_outbound_order`
  ADD COLUMN `version` int(0) NOT NULL DEFAULT 0 COMMENT '乐观锁版本号(订单级CAS)' AFTER `order_status`;

-- ============================================================
-- 3. wms_idempotent_log 补列 + UNIQUE 索引（G3/G4 致命）
-- ============================================================
ALTER TABLE `wms_idempotent_log`
  ADD COLUMN `processing_expire_at` datetime(0) DEFAULT NULL COMMENT '处理超时时间(R2 接管判定)' AFTER `process_status`,
  ADD COLUMN `owner_instance` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '持有实例标识(R2 CAS抢占)' AFTER `processing_expire_at`,
  ADD COLUMN `heartbeat_at` datetime(0) DEFAULT NULL COMMENT '心跳续期时间(R2)' AFTER `owner_instance`,
  ADD COLUMN `canonical_items` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '标准item序列(R3, 首次按skuId排序后供重试复用)' AFTER `heartbeat_at`,
  ADD UNIQUE INDEX `uk_idempotent_key`(`idempotent_key`) USING BTREE,
  ADD INDEX `idx_process_status_expire`(`process_status`, `processing_expire_at`) USING BTREE;

-- ============================================================
-- 4. wms_inventory_flow 补 uk_flow_no UNIQUE 索引（G6）
-- ============================================================
ALTER TABLE `wms_inventory_flow`
  ADD UNIQUE INDEX `uk_flow_no`(`flow_no`) USING BTREE,
  ADD INDEX `idx_biz_no_biz_type`(`biz_no`, `biz_type`) USING BTREE,
  ADD INDEX `idx_inventory_id`(`inventory_id`) USING BTREE;

-- ============================================================
-- 5. 新建 wms_inventory_compensate（R1 补偿事件表）
--    存 RELEASE_REVERT_PENDING / MQ_RETRY_PENDING 两类补偿事件
--    补偿 Job 按此表幂等重试，对账 Job 兜底校验
-- ============================================================
DROP TABLE IF EXISTS `wms_inventory_compensate`;
CREATE TABLE `wms_inventory_compensate`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '补偿事件ID(全局唯一, MQ重发复用此ID, R5)',
  `event_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '事件类型 RELEASE_REVERT_PENDING/MQ_RETRY_PENDING',
  `biz_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务键(=幂等键 orderId:operationType:businessNo, R5跨系统)',
  `reservation_id` bigint(0) DEFAULT NULL COMMENT '关联预占单ID',
  `order_id` bigint(0) DEFAULT NULL COMMENT '关联出库单ID',
  `payload` text CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '补偿负载JSON(items/reservation快照/MQ消息体)',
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
-- 6. 新建 wms_diff_order（R6 确认后缺货差异单）
--    confirm 后拣货实物不足 → 触发差异单, 绝不回退 reservation 状态
--    状态机: SHORT_PICK_PENDING → LOSS_PENDING/RESTOCK_PENDING → LOSS_DONE/RESTOCK_DONE
--    available 修复仅经 RESTOCK 路径, 绝不调用 release.lua 二次释放
-- ============================================================
DROP TABLE IF EXISTS `wms_diff_order`;
CREATE TABLE `wms_diff_order`  (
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
  `shortage_qty` int(0) NOT NULL COMMENT '短缺数量(已确认未发出的缺口)',
  `diff_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '差异类型 LOSS盘亏报损/RESTOCK可补货',
  `diff_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '差异状态 0待处理(SHORT_PICK_PENDING) 1盘亏中(LOSS_PENDING) 2可补货中(RESTOCK_PENDING) 3盘亏完成(LOSS_DONE) 4补货完成(RESTOCK_DONE)',
  `reverse_flow_id` bigint(0) DEFAULT NULL COMMENT '反向流水ID(报损减总库存的flow_id)',
  `restock_flow_id` bigint(0) DEFAULT NULL COMMENT '补货流水ID(available += 缺口的flow_id)',
  `downstream_event_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '下游撤销/补发事件ID(R5跨系统幂等)',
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

SET FOREIGN_KEY_CHECKS = 1;

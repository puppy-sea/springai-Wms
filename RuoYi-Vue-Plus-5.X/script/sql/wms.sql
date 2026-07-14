-- ============================================================
-- WMS-AI 核心业务表 DDL（T0 落库，2026-07-08 由业务侧 Navicat 建表后回填）
-- 库：monitor-admin @ localhost:13306 (MySQL 8.3)
-- 说明：此文件为环境可复现用，与 live DB 保持一致。
-- 注意：部分字段与 T0-2 模块1 v2.0 设计存在缺口（见 designs/T0-2-module1-core-transaction.md §0.2），
--       需补列/补表/补索引，详见设计文档与审查记录。
-- ============================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ----------------------------
-- Table structure for wms_area
-- ----------------------------
DROP TABLE IF EXISTS `wms_area`;
CREATE TABLE `wms_area`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `area_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '库区编码',
  `area_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '库区名称',
  `area_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '库区类型',
  `sort_order` int(0) NOT NULL DEFAULT 0 COMMENT '排序',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库区表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_idempotent_log
-- ----------------------------
DROP TABLE IF EXISTS `wms_idempotent_log`;
CREATE TABLE `wms_idempotent_log`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `idempotent_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '幂等键',
  `biz_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务单号',
  `biz_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务类型',
  `source_system` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '来源系统',
  `source_message_id` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '来源消息ID',
  `process_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '处理状态 0初始化 1处理中 2处理成功 3处理失败',
  `process_time` datetime(0) DEFAULT NULL COMMENT '处理时间',
  `result_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '结果编码',
  `result_msg` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '结果信息',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '幂等日志表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_inventory
-- ----------------------------
DROP TABLE IF EXISTS `wms_inventory`;
CREATE TABLE `wms_inventory`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '总库存',
  `available_qty` int(0) NOT NULL DEFAULT 0 COMMENT '可用库存',
  `locked_qty` int(0) NOT NULL DEFAULT 0 COMMENT '锁定库存',
  `frozen_qty` int(0) NOT NULL DEFAULT 0 COMMENT '冻结库存',
  `version` int(0) NOT NULL DEFAULT 0 COMMENT '版本号',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '记录状态 1正常 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存汇总表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_inventory_detail
-- ----------------------------
DROP TABLE IF EXISTS `wms_inventory_detail`;
CREATE TABLE `wms_inventory_detail`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `inventory_id` bigint(0) NOT NULL COMMENT '库存汇总ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `location_id` bigint(0) NOT NULL COMMENT '库位ID',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '批次号',
  `production_date` date DEFAULT NULL COMMENT '生产日期',
  `expiry_date` date DEFAULT NULL COMMENT '过期日期',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '总库存',
  `available_qty` int(0) NOT NULL DEFAULT 0 COMMENT '可用库存',
  `locked_qty` int(0) NOT NULL DEFAULT 0 COMMENT '锁定库存',
  `frozen_qty` int(0) NOT NULL DEFAULT 0 COMMENT '冻结库存',
  `occupy_status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '占用状态 1可用 2锁定 3冻结',
  `version` int(0) NOT NULL DEFAULT 0 COMMENT '版本号',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1正常 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存明细表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_inventory_flow
-- ----------------------------
DROP TABLE IF EXISTS `wms_inventory_flow`;
CREATE TABLE `wms_inventory_flow`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `flow_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '流水号',
  `biz_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务单号',
  `biz_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务类型 INBOUND/OUTBOUND/ADJUST/LOCK/UNLOCK',
  `operation_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '操作类型 INCREASE/DECREASE/LOCK/FREEZE/RELEASE',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `inventory_id` bigint(0) DEFAULT NULL COMMENT '库存汇总ID',
  `inventory_detail_id` bigint(0) DEFAULT NULL COMMENT '库存明细ID',
  `location_id` bigint(0) DEFAULT NULL COMMENT '库位ID',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '批次号',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `change_qty` int(0) NOT NULL COMMENT '变更数量',
  `before_total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更前总库存',
  `after_total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更后总库存',
  `before_available_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更前可用库存',
  `after_available_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更后可用库存',
  `before_locked_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更前锁定库存',
  `after_locked_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更后锁定库存',
  `before_frozen_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更前冻结库存',
  `after_frozen_qty` int(0) NOT NULL DEFAULT 0 COMMENT '变更后冻结库存',
  `source_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '来源单号',
  `source_order_item_id` bigint(0) DEFAULT NULL COMMENT '来源单据明细ID',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存流水表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_inventory_lock
-- ----------------------------
DROP TABLE IF EXISTS `wms_inventory_lock`;
CREATE TABLE `wms_inventory_lock`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `lock_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '锁定单号',
  `biz_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务单号',
  `biz_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务类型',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `inventory_id` bigint(0) DEFAULT NULL COMMENT '库存汇总ID',
  `inventory_detail_id` bigint(0) DEFAULT NULL COMMENT '库存明细ID',
  `location_id` bigint(0) DEFAULT NULL COMMENT '库位ID',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '批次号',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `lock_qty` int(0) NOT NULL DEFAULT 0 COMMENT '锁定数量',
  `lock_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '锁定状态 0初始化 1已锁定 2已释放 3已扣减',
  `lock_reason` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '锁定原因',
  `expire_time` datetime(0) DEFAULT NULL COMMENT '过期时间',
  `release_time` datetime(0) DEFAULT NULL COMMENT '释放时间',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存锁定表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_location
-- ----------------------------
DROP TABLE IF EXISTS `wms_location`;
CREATE TABLE `wms_location`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `area_id` bigint(0) NOT NULL COMMENT '库区ID',
  `location_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '库位编码',
  `location_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '库位名称',
  `location_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '库位类型',
  `capacity` int(0) DEFAULT NULL COMMENT '容量',
  `pick_priority` int(0) NOT NULL DEFAULT 0 COMMENT '拣货优先级',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `lock_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '锁定状态 0未锁定 1已锁定',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库位表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_outbound_order
-- ----------------------------
DROP TABLE IF EXISTS `wms_outbound_order`;
CREATE TABLE `wms_outbound_order`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '出库单号',
  `biz_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务单号',
  `order_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '单据类型 SALE/TRANSFER/RETURN_SUPPLIER/ADJUST',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `customer_id` bigint(0) DEFAULT NULL COMMENT '客户ID',
  `source_system` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '来源系统',
  `source_order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '来源单号',
  `order_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '单据状态 0新建 1预占中 2预占成功 3拣货中 4已出库 5失败 6已取消',
  `total_item_count` int(0) NOT NULL DEFAULT 0 COMMENT '明细行数',
  `total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '总数量',
  `pre_occupy_success` tinyint(0) NOT NULL DEFAULT 0 COMMENT '是否预占成功 0否 1是',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '出库单表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_outbound_order_item
-- ----------------------------
DROP TABLE IF EXISTS `wms_outbound_order_item`;
CREATE TABLE `wms_outbound_order_item`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `order_id` bigint(0) NOT NULL COMMENT '出库单ID',
  `order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '出库单号',
  `line_no` int(0) NOT NULL DEFAULT 1 COMMENT '行号',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '期望货品状态字典值',
  `request_qty` int(0) NOT NULL COMMENT '申请数量',
  `reserved_qty` int(0) NOT NULL DEFAULT 0 COMMENT '已预占数量',
  `picked_qty` int(0) NOT NULL DEFAULT 0 COMMENT '已拣数量',
  `shipped_qty` int(0) NOT NULL DEFAULT 0 COMMENT '已出库数量',
  `item_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '明细状态 0新建 1预占中 2预占成功 3拣货中 4已完成 5失败 6取消',
  `batch_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '指定批次号',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '出库单明细表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_product
-- ----------------------------
DROP TABLE IF EXISTS `wms_product`;
CREATE TABLE `wms_product`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `product_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品编码',
  `product_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品名称',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `brand_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '品牌名称',
  `product_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '货品类型',
  `unit` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '基础单位',
  `shelf_life_days` int(0) DEFAULT NULL COMMENT '保质期天数',
  `temperature_zone` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '温层类型 常温/冷藏/冷冻',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '货品主表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_product_category
-- ----------------------------
DROP TABLE IF EXISTS `wms_product_category`;
CREATE TABLE `wms_product_category`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `parent_id` bigint(0) NOT NULL DEFAULT 0 COMMENT '父分类ID，0表示根节点',
  `category_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '分类编码',
  `category_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '分类名称',
  `category_level` int(0) NOT NULL DEFAULT 1 COMMENT '分类层级',
  `sort_order` int(0) NOT NULL DEFAULT 0 COMMENT '排序号',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '货品分类表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_sku
-- ----------------------------
DROP TABLE IF EXISTS `wms_sku`;
CREATE TABLE `wms_sku`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `sku_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT 'SKU编码',
  `sku_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT 'SKU名称',
  `model_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '货品型号',
  `spec_json` json COMMENT '规格属性JSON',
  `barcode` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '默认条码',
  `brand_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '品牌',
  `unit` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '单位',
  `weight` decimal(10, 2) DEFAULT NULL COMMENT '重量',
  `length` decimal(10, 2) DEFAULT NULL COMMENT '长度',
  `width` decimal(10, 2) DEFAULT NULL COMMENT '宽度',
  `height` decimal(10, 2) DEFAULT NULL COMMENT '高度',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = 'SKU表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_stock_reservation
-- ----------------------------
DROP TABLE IF EXISTS `wms_stock_reservation`;
CREATE TABLE `wms_stock_reservation`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `reservation_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '预占单号',
  `biz_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '业务单号',
  `order_id` bigint(0) NOT NULL COMMENT '出库单ID',
  `order_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '出库单号',
  `order_item_id` bigint(0) DEFAULT NULL COMMENT '出库单明细ID',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `product_id` bigint(0) NOT NULL COMMENT '货品名称ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `goods_status` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '货品状态字典值',
  `request_qty` int(0) NOT NULL COMMENT '请求预占数量',
  `reserved_qty` int(0) NOT NULL DEFAULT 0 COMMENT '实际预占数量',
  `reservation_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '状态 0初始化 1预占成功 2预占失败 3已确认扣减 4已释放',
  `fail_reason` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '失败原因',
  `idempotent_key` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '幂等键',
  `expire_time` datetime(0) DEFAULT NULL COMMENT '预占过期时间',
  `confirm_time` datetime(0) DEFAULT NULL COMMENT '确认扣减时间',
  `release_time` datetime(0) DEFAULT NULL COMMENT '释放时间',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '库存预占表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- Table structure for wms_warehouse
-- ----------------------------
DROP TABLE IF EXISTS `wms_warehouse`;
CREATE TABLE `wms_warehouse`  (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `warehouse_code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '仓库编码',
  `warehouse_name` varchar(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NOT NULL COMMENT '仓库名称',
  `warehouse_type` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '仓库类型',
  `principal` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '负责人',
  `phone` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '联系电话',
  `province` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '省',
  `city` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '市',
  `district` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '区',
  `address` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '详细地址',
  `status` tinyint(0) NOT NULL DEFAULT 1 COMMENT '状态 1启用 0停用',
  `remark` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci DEFAULT NULL COMMENT '备注',
  `create_by` bigint(0) DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_by` bigint(0) DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0) COMMENT '更新时间',
  `deleted` tinyint(0) NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '仓库表' ROW_FORMAT = Dynamic;

SET FOREIGN_KEY_CHECKS = 1;

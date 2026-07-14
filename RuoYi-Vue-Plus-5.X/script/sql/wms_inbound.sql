-- WMS 入库管理 DDL
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE IF NOT EXISTS `wms_inbound_order` (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `order_no` varchar(64) NOT NULL COMMENT '入库单号',
  `biz_no` varchar(64) NOT NULL COMMENT '业务单号',
  `order_type` varchar(32) NOT NULL COMMENT '单据类型 PURCHASE采购入库/TRANSFER调拨入库/RETURN退货入库',
  `warehouse_id` bigint(0) NOT NULL COMMENT '仓库ID',
  `owner_id` bigint(0) NOT NULL COMMENT '货主ID',
  `supplier_id` bigint(0) DEFAULT NULL COMMENT '供应商ID',
  `source_system` varchar(32) DEFAULT NULL COMMENT '来源系统',
  `source_order_no` varchar(64) DEFAULT NULL COMMENT '来源单号',
  `order_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '0新建 1已入库 2已上架 3已取消',
  `total_item_count` int(0) NOT NULL DEFAULT 0 COMMENT '明细行数',
  `total_qty` int(0) NOT NULL DEFAULT 0 COMMENT '总数量',
  `remark` varchar(500) DEFAULT NULL,
  `create_by` bigint(0) DEFAULT NULL,
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_by` bigint(0) DEFAULT NULL,
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0),
  `deleted` tinyint(0) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE INDEX `uk_inbound_order_no`(`order_no`),
  INDEX `idx_inbound_biz_no`(`biz_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='入库单表';

CREATE TABLE IF NOT EXISTS `wms_inbound_order_item` (
  `id` bigint(0) NOT NULL COMMENT '主键ID',
  `order_id` bigint(0) NOT NULL COMMENT '入库单ID',
  `order_no` varchar(64) NOT NULL COMMENT '入库单号',
  `line_no` int(0) NOT NULL DEFAULT 1 COMMENT '行号',
  `product_id` bigint(0) NOT NULL COMMENT '货品ID',
  `sku_id` bigint(0) NOT NULL COMMENT 'SKU ID',
  `category_id` bigint(0) DEFAULT NULL COMMENT '货品分类ID',
  `goods_status` varchar(32) DEFAULT NULL COMMENT '货品状态',
  `expect_qty` int(0) NOT NULL COMMENT '预期数量',
  `received_qty` int(0) NOT NULL DEFAULT 0 COMMENT '已入库数量',
  `putaway_qty` int(0) NOT NULL DEFAULT 0 COMMENT '已上架数量',
  `item_status` tinyint(0) NOT NULL DEFAULT 0 COMMENT '0新建 1已入库 2已上架 3已取消',
  `batch_no` varchar(64) DEFAULT NULL COMMENT '批次号',
  `production_date` date DEFAULT NULL COMMENT '生产日期',
  `expiry_date` date DEFAULT NULL COMMENT '过期日期',
  `location_id` bigint(0) DEFAULT NULL COMMENT '上架库位ID',
  `remark` varchar(500) DEFAULT NULL,
  `create_by` bigint(0) DEFAULT NULL,
  `create_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_by` bigint(0) DEFAULT NULL,
  `update_time` datetime(0) NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP(0),
  `deleted` tinyint(0) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  INDEX `idx_inbound_item_order_id`(`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='入库单明细表';

SET FOREIGN_KEY_CHECKS = 1;

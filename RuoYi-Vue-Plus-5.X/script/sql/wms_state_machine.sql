-- 事件溯源 + 状态机引擎 DDL
SET NAMES utf8mb4;

-- 状态机配置表: 定义每个实体的合法状态迁移
CREATE TABLE IF NOT EXISTS `wms_state_config` (
  `id` bigint NOT NULL COMMENT '主键ID',
  `entity_type` varchar(32) NOT NULL COMMENT '实体类型 RESERVATION/OUTBOUND_ORDER/DIFF_ORDER/WAVE',
  `from_status` int NOT NULL COMMENT '源状态',
  `to_status` int NOT NULL COMMENT '目标状态',
  `action` varchar(32) NOT NULL COMMENT '触发动作 PREEMPT/CONFIRM/RELEASE/CANCEL/TIMEOUT/LOSS/RESTOCK',
  `guard_condition` varchar(500) DEFAULT NULL COMMENT '守卫条件(SpEL表达式, 可空)',
  `description` varchar(200) DEFAULT NULL COMMENT '描述',
  `enabled` tinyint NOT NULL DEFAULT 1 COMMENT '是否启用',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  INDEX `idx_entity_from`(`entity_type`, `from_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='状态机配置表';

-- 初始化: 预占状态机 (0初始化→1预占成功→3已确认/4已释放; 1→2预占失败)
INSERT INTO `wms_state_config` (`id`, `entity_type`, `from_status`, `to_status`, `action`, `description`) VALUES
-- RESERVATION 状态机
(1, 'RESERVATION', 0, 1, 'PREEMPT', '初始化→预占成功'),
(2, 'RESERVATION', 0, 2, 'PREEMPT_FAIL', '初始化→预占失败'),
(3, 'RESERVATION', 1, 3, 'CONFIRM', '预占成功→已确认扣减'),
(4, 'RESERVATION', 1, 4, 'RELEASE', '预占成功→已释放'),
-- OUTBOUND_ORDER 状态机
(5, 'OUTBOUND_ORDER', 0, 2, 'PREEMPT', '新建→预占成功'),
(6, 'OUTBOUND_ORDER', 0, 5, 'PREEMPT_FAIL', '新建→失败'),
(7, 'OUTBOUND_ORDER', 2, 3, 'CONFIRM', '预占成功→拣货中(已确认)'),
(8, 'OUTBOUND_ORDER', 2, 6, 'CANCEL', '预占成功→已取消'),
(9, 'OUTBOUND_ORDER', 3, 4, 'SHIP', '拣货中→已出库'),
-- DIFF_ORDER 状态机
(10, 'DIFF_ORDER', 0, 1, 'LOSS', '待处理→盘亏中'),
(11, 'DIFF_ORDER', 0, 2, 'RESTOCK', '待处理→可补货中'),
(12, 'DIFF_ORDER', 1, 3, 'LOSS_DONE', '盘亏中→盘亏完成'),
(13, 'DIFF_ORDER', 2, 4, 'RESTOCK_DONE', '可补货中→补货完成'),
-- WAVE 状态机
(14, 'WAVE', 0, 1, 'EXECUTE', '待执行→执行中'),
(15, 'WAVE', 1, 2, 'COMPLETE', '执行中→已完成'),
(16, 'WAVE', 0, 3, 'CANCEL', '待执行→已取消'),
(17, 'WAVE', 1, 3, 'CANCEL', '执行中→已取消')
ON DUPLICATE KEY UPDATE `id` = `id`;

SET FOREIGN_KEY_CHECKS = 1;

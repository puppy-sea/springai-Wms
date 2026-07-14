import type { VxeGridProps } from '#/adapter/vxe-table';

import { ORDER_STATUS_OPTIONS } from '#/api/wms/outbound';

/** 出库单状态 tag 颜色映射 */
export const orderStatusColor: Record<number, string> = {
  0: 'default',   // 新建
  1: 'processing', // 预占中
  2: 'success',    // 预占成功
  3: 'processing', // 拣货中
  4: 'success',    // 已出库
  5: 'error',      // 失败
  6: 'warning',    // 已取消
};

export const orderStatusText: Record<number, string> = {
  0: '新建', 1: '预占中', 2: '预占成功', 3: '拣货中', 4: '已出库', 5: '失败', 6: '已取消',
};

/** 搜索表单 */
export const querySchema = [
  { component: 'Input', fieldName: 'orderNo', label: '单号' },
  {
    component: 'Select',
    componentProps: { options: ORDER_STATUS_OPTIONS, allowClear: true },
    fieldName: 'orderStatus',
    label: '状态',
  },
  { component: 'InputNumber', fieldName: 'warehouseId', label: '仓库ID' },
];

/** 表格列 */
export const columns: VxeGridProps['columns'] = [
  { type: 'checkbox', width: 50 },
  { field: 'orderNo', title: '出库单号', minWidth: 160 },
  { field: 'orderType', title: '类型', width: 90 },
  { field: 'orderStatus', title: '状态', slots: { default: 'orderStatus' }, width: 100 },
  { field: 'totalQty', title: '总数量', width: 90 },
  { field: 'preOccupySuccess', title: '预占', slots: { default: 'preOccupy' }, width: 70 },
  { field: 'warehouseId', title: '仓库', width: 90 },
  { field: 'createTime', title: '创建时间', minWidth: 160 },
  { field: 'action', fixed: 'right', slots: { default: 'action' }, title: '操作', width: 260 },
];

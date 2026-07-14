import type { VxeGridProps } from '#/adapter/vxe-table';

export const querySchema = [
  { component: 'InputNumber', fieldName: 'skuId', label: 'SKU ID' },
  { component: 'InputNumber', fieldName: 'warehouseId', label: '仓库ID' },
  { component: 'InputNumber', fieldName: 'ownerId', label: '货主ID' },
];

export const columns: VxeGridProps['columns'] = [
  { field: 'id', title: 'ID', width: 80 },
  { field: 'warehouseId', title: '仓库', width: 90 },
  { field: 'ownerId', title: '货主', width: 90 },
  { field: 'productId', title: '货品ID', width: 100 },
  { field: 'skuId', title: 'SKU ID', width: 100 },
  { field: 'goodsStatus', title: '状态', width: 90 },
  { field: 'totalQty', title: '总库存', width: 90 },
  { field: 'availableQty', title: '可用', slots: { default: 'available' }, width: 90 },
  { field: 'lockedQty', title: '锁定', width: 90 },
  { field: 'frozenQty', title: '冻结', width: 90 },
  { field: 'version', title: '版本', width: 70 },
  { field: 'updateTime', title: '更新时间', minWidth: 160 },
  { field: 'action', title: '操作', width: 100, slots: { default: 'action' } },
];

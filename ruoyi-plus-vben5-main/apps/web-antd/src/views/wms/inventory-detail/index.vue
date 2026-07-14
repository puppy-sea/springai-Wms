<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';

import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { Page } from '@vben/common-ui';
import { inventoryDetailList } from '#/api/wms/inventory-detail';

const OCCUPY_STATUS: Record<number, { color: string; text: string }> = {
  1: { color: 'success', text: '可用' },
  2: { color: 'processing', text: '锁定' },
  3: { color: 'warning', text: '冻结' },
};

const formOptions: VbenFormProps = {
  schema: [
    { fieldName: 'skuId', label: 'SKU ID', component: 'InputNumber' },
    { fieldName: 'warehouseId', label: '仓库ID', component: 'InputNumber' },
    { fieldName: 'batchNo', label: '批次号', component: 'Input' },
    {
      fieldName: 'occupyStatus',
      label: '占用状态',
      component: 'Select',
      componentProps: {
        allowClear: true,
        options: Object.entries(OCCUPY_STATUS).map(([v, { text }]) => ({ label: text, value: Number(v) })),
      },
    },
  ],
  commonConfig: { labelWidth: 80, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-4',
};

const gridOptions: VxeGridProps = {
  columns: [
    { type: 'seq', width: 50, title: '#' },
    { field: 'skuId', title: 'SKU', width: 90 },
    { field: 'warehouseId', title: '仓库', width: 80 },
    { field: 'locationId', title: '库位', width: 80 },
    { field: 'batchNo', title: '批次号', width: 120 },
    { field: 'productionDate', title: '生产日期', width: 120 },
    { field: 'expiryDate', title: '过期日期', width: 120 },
    { field: 'goodsStatus', title: '货品状态', width: 90 },
    { field: 'totalQty', title: '总库存', width: 80 },
    { field: 'availableQty', title: '可用', width: 80 },
    { field: 'lockedQty', title: '锁定', width: 80 },
    { field: 'frozenQty', title: '冻结', width: 80 },
    { field: 'occupyStatus', title: '占用状态', width: 100, slots: { default: 'occupyStatus' } },
    { field: 'createTime', title: '创建时间', width: 160 },
  ],
  height: 'auto',
  pagerConfig: {},
  proxyConfig: {
    ajax: {
      query: async ({ page }, formValues = {}) => {
        return await inventoryDetailList({ pageNum: page.currentPage, pageSize: page.pageSize, ...formValues });
      },
    },
  },
  rowConfig: { keyField: 'id' },
};

const [BasicTable] = useVbenVxeGrid({ formOptions, gridOptions });
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="库存明细(库位/批次/效期)">
      <template #occupyStatus="{ row }">
        <a-tag :color="(OCCUPY_STATUS[row.occupyStatus] ?? { color: 'default' }).color">
          {{ (OCCUPY_STATUS[row.occupyStatus] ?? { text: row.occupyStatus }).text }}
        </a-tag>
      </template>
    </BasicTable>
  </Page>
</template>

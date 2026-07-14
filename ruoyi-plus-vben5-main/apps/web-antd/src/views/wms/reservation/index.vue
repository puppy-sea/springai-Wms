<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';

import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { Page } from '@vben/common-ui';
import { reservationList } from '#/api/wms/reservation';

const STATUS_MAP: Record<number, { color: string; text: string }> = {
  0: { color: 'default', text: '初始化' },
  1: { color: 'processing', text: '预占成功' },
  2: { color: 'error', text: '预占失败' },
  3: { color: 'success', text: '已确认扣减' },
  4: { color: 'warning', text: '已释放' },
};

const formOptions: VbenFormProps = {
  schema: [
    { fieldName: 'orderId', label: '订单ID', component: 'InputNumber' },
    {
      fieldName: 'reservationStatus',
      label: '状态',
      component: 'Select',
      componentProps: {
        allowClear: true,
        options: Object.entries(STATUS_MAP).map(([v, { text }]) => ({ label: text, value: Number(v) })),
      },
    },
  ],
  commonConfig: { labelWidth: 70, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3',
};

const gridOptions: VxeGridProps = {
  columns: [
    { type: 'seq', width: 50, title: '#' },
    { field: 'reservationNo', title: '预占单号', width: 180 },
    { field: 'orderNo', title: '出库单号', width: 160 },
    { field: 'skuId', title: 'SKU', width: 90 },
    { field: 'requestQty', title: '请求数', width: 80 },
    { field: 'reservedQty', title: '已预占', width: 80 },
    { field: 'reservationStatus', title: '状态', width: 110, slots: { default: 'reservationStatus' } },
    { field: 'lastOp', title: '最后操作', width: 100 },
    { field: 'expireTime', title: '过期时间', width: 160 },
    { field: 'createTime', title: '创建时间', width: 160 },
  ],
  height: 'auto',
  pagerConfig: {},
  proxyConfig: {
    ajax: {
      query: async ({ page }, formValues = {}) => {
        return await reservationList({ pageNum: page.currentPage, pageSize: page.pageSize, ...formValues });
      },
    },
  },
  rowConfig: { keyField: 'id' },
};

const [BasicTable] = useVbenVxeGrid({ formOptions, gridOptions });
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="预占记录">
      <template #reservationStatus="{ row }">
        <a-tag :color="(STATUS_MAP[row.reservationStatus] ?? { color: 'default' }).color">
          {{ (STATUS_MAP[row.reservationStatus] ?? { text: row.reservationStatus }).text }}
        </a-tag>
      </template>
    </BasicTable>
  </Page>
</template>

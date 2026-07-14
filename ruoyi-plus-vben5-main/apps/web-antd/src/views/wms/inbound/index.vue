<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';
import type { InboundOrder } from '#/api/wms/inbound';

import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { Page, useVbenDrawer } from '@vben/common-ui';
import { inboundList, inboundReceive } from '#/api/wms/inbound';
import { message, Modal } from 'ant-design-vue';
import CreateDrawer from './drawer.vue';

const STATUS_TEXT: Record<number, { color: string; text: string }> = {
  0: { color: 'default', text: '新建' },
  1: { color: 'processing', text: '已入库' },
  2: { color: 'success', text: '已上架' },
  3: { color: 'error', text: '已取消' },
};

const formOptions: VbenFormProps = {
  schema: [
    { fieldName: 'orderNo', label: '入库单号', component: 'Input' },
    {
      fieldName: 'orderStatus',
      label: '状态',
      component: 'Select',
      componentProps: {
        allowClear: true,
        options: Object.entries(STATUS_TEXT).map(([v, { text }]) => ({ label: text, value: Number(v) })),
      },
    },
  ],
  commonConfig: { labelWidth: 70, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3',
};

const gridOptions: VxeGridProps = {
  columns: [
    { type: 'seq', width: 50, title: '#' },
    { field: 'orderNo', title: '入库单号', width: 180 },
    { field: 'bizNo', title: '业务单号', width: 160 },
    { field: 'orderType', title: '类型', width: 100 },
    { field: 'warehouseId', title: '仓库', width: 70 },
    { field: 'totalItemCount', title: '明细行数', width: 80 },
    { field: 'totalQty', title: '总数量', width: 80 },
    { field: 'orderStatus', title: '状态', width: 100, slots: { default: 'orderStatus' } },
    { field: 'createTime', title: '创建时间', width: 160 },
    { field: 'action', title: '操作', width: 120, slots: { default: 'action' } },
  ],
  height: 'auto',
  pagerConfig: {},
  proxyConfig: {
    ajax: {
      query: async ({ page }, formValues = {}) => {
        return await inboundList({ pageNum: page.currentPage, pageSize: page.pageSize, ...formValues });
      },
    },
  },
  rowConfig: { keyField: 'id' },
};

const [BasicTable, tableApi] = useVbenVxeGrid({ formOptions, gridOptions });
const [Drawer, drawerApi] = useVbenDrawer({ connectedComponent: CreateDrawer });

function handleCreate() {
  drawerApi.setData({});
  drawerApi.open();
}

async function handleReceive(row: InboundOrder) {
  Modal.confirm({
    title: '确认入库？',
    content: `入库单 ${row.orderNo}，共 ${row.totalQty} 件`,
    onOk: async () => {
      await inboundReceive(row.id, 'UI-' + Date.now());
      message.success('入库成功');
      tableApi.query();
    },
  });
}
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="入库单管理">
      <template #toolbar-tools>
        <a-button type="primary" @click="handleCreate">建单</a-button>
      </template>

      <template #orderStatus="{ row }">
        <a-tag :color="(STATUS_TEXT[row.orderStatus] ?? { color: 'default' }).color">
          {{ (STATUS_TEXT[row.orderStatus] ?? { text: row.orderStatus }).text }}
        </a-tag>
      </template>

      <template #action="{ row }">
        <a-button v-if="row.orderStatus === 0" type="link" size="small" @click="handleReceive(row)">入库</a-button>
      </template>
    </BasicTable>

    <Drawer @reload="tableApi.query()" />
  </Page>
</template>

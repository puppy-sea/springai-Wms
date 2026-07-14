<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';
import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { Page, useVbenDrawer } from '@vben/common-ui';
import { warehouseList, warehouseDelete } from '#/api/wms/warehouse';
import { message, Modal } from 'ant-design-vue';
import CreateDrawer from './drawer.vue';

const formOptions: VbenFormProps = {
  schema: [
    { fieldName: 'warehouseName', label: '名称', component: 'Input' },
    { fieldName: 'status', label: '状态', component: 'Select', componentProps: { allowClear: true, options: [{ label: '启用', value: 1 }, { label: '停用', value: 0 }] } },
  ],
  commonConfig: { labelWidth: 60, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3',
};

const gridOptions: VxeGridProps = {
  columns: [
    { type: 'seq', width: 50, title: '#' },
    { field: 'warehouseName', title: 'warehouseName', minWidth: 120 },
    { field: 'status', title: '状态', width: 80, slots: { default: 'status' } },
    { field: 'remark', title: '备注', minWidth: 120 },
    { field: 'createTime', title: '创建时间', width: 160 },
    { field: 'action', title: '操作', width: 150, slots: { default: 'action' } },
  ],
  height: 'auto',
  pagerConfig: {},
  proxyConfig: { ajax: { query: async ({ page }, formValues = {}) => {
    return await warehouseList({ pageNum: page.currentPage, pageSize: page.pageSize, ...formValues });
  } } },
  rowConfig: { keyField: 'id' },
};

const [BasicTable, tableApi] = useVbenVxeGrid({ formOptions, gridOptions });
const [Drawer, drawerApi] = useVbenDrawer({ connectedComponent: CreateDrawer });

function handleCreate() { drawerApi.setData({}); drawerApi.open(); }
function handleEdit(row: any) { drawerApi.setData({ record: row }); drawerApi.open(); }
function handleDelete(row: any) {
  Modal.confirm({ title: '确认删除？', onOk: async () => {
    await warehouseDelete(row.id); message.success('删除成功'); tableApi.query();
  } });
}
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="Warehouse管理">
      <template #toolbar-tools>
        <a-button type="primary" @click="handleCreate">新增</a-button>
      </template>
      <template #status="{ row }">
        <a-tag :color="row.status === 1 ? 'success' : 'default'">{{ row.status === 1 ? '启用' : '停用' }}</a-tag>
      </template>
      <template #action="{ row }">
        <a-button type="link" size="small" @click="handleEdit(row)">编辑</a-button>
        <a-button type="link" size="small" danger @click="handleDelete(row)">删除</a-button>
      </template>
    </BasicTable>
    <Drawer @reload="tableApi.query()" />
  </Page>
</template>

<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';
import type { OutboundOrder } from '#/api/wms/outbound/model';

import { Page, useVbenDrawer } from '@vben/common-ui';
import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { outboundList, outboundDetail, reserve, confirm, release } from '#/api/wms/outbound';
import { message } from 'ant-design-vue';
import { columns, querySchema, orderStatusColor, orderStatusText } from './data';
import CreateDrawer from './drawer.vue';

const formOptions: VbenFormProps = {
  schema: querySchema,
  commonConfig: { labelWidth: 70, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3',
};

const gridOptions: VxeGridProps = {
  columns,
  height: 'auto',
  keepSource: true,
  pagerConfig: {},
  proxyConfig: {
    ajax: {
      query: async ({ page }, formValues = {}) => {
        return await outboundList({
          pageNum: page.currentPage,
          pageSize: page.pageSize,
          ...formValues,
        });
      },
    },
  },
  rowConfig: { keyField: 'id' },
};

const [BasicTable, tableApi] = useVbenVxeGrid({ formOptions, gridOptions });

const [Drawer, drawerApi] = useVbenDrawer({
  connectedComponent: CreateDrawer,
});

function handleCreate() {
  drawerApi.setData({});
  drawerApi.open();
}

async function handleReserve(row: OutboundOrder) {
  const detail = await outboundDetail(row.id);
  const order = detail.data ?? detail;
  if (!order?.items?.length) {
    message.warning('无明细行');
    return;
  }
  await reserve({
    orderId: order.id,
    orderNo: order.orderNo,
    warehouseId: order.warehouseId,
    ownerId: order.ownerId,
    businessNo: 'UI-' + Date.now(),
    expireSeconds: 1800,
    lines: order.items.map((it) => ({
      orderItemId: it.id,
      productId: it.productId,
      skuId: it.skuId,
      goodsStatus: it.goodsStatus ?? 'GOOD',
      qty: it.requestQty,
    })),
  });
  tableApi.query();
}

async function handleConfirm(row: OutboundOrder) {
  await confirm({ orderId: row.id, businessNo: 'UI-' + Date.now() });
  tableApi.query();
}

async function handleRelease(row: OutboundOrder) {
  await release({ orderId: row.id, businessNo: 'UI-' + Date.now(), reason: 'CANCEL' });
  tableApi.query();
}
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="出库单管理">
      <template #toolbar-tools>
        <Space>
          <a-button type="primary" @click="handleCreate">建单</a-button>
        </Space>
      </template>

      <template #orderStatus="{ row }">
        <a-tag :color="orderStatusColor[row.orderStatus] ?? 'default'">
          {{ orderStatusText[row.orderStatus] ?? row.orderStatus }}
        </a-tag>
      </template>

      <template #preOccupy="{ row }">
        <a-tag :color="row.preOccupySuccess ? 'success' : 'default'">
          {{ row.preOccupySuccess ? '是' : '否' }}
        </a-tag>
      </template>

      <template #action="{ row }">
        <Space>
          <a-button type="link" size="small" @click="$router.push(`/wms/outbound/${row.id}`)">详情</a-button>
          <a-button
            v-if="row.orderStatus === 0"
            type="link"
            size="small"
            @click="handleReserve(row)"
          >预占</a-button>
          <a-button
            v-if="row.orderStatus === 2"
            type="link"
            size="small"
            @click="handleConfirm(row)"
          >确认</a-button>
          <a-popconfirm
            v-if="row.orderStatus === 2"
            title="确认释放此预占？"
            @confirm="handleRelease(row)"
          >
            <a-button type="link" size="small" danger>释放</a-button>
          </a-popconfirm>
        </Space>
      </template>
    </BasicTable>

    <Drawer @reload="tableApi.query()" />
  </Page>
</template>

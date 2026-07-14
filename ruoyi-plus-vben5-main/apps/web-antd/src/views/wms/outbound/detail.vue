<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Page } from '@vben/common-ui';
import { outboundDetail } from '#/api/wms/outbound';
import { message } from 'ant-design-vue';

const route = useRoute();
const router = useRouter();
const loading = ref(false);
const order = ref<any>({});
const items = ref<any[]>([]);
const reservations = ref<any[]>([]);

const STATUS_TEXT: Record<number, string> = { 0: '新建', 1: '预占中', 2: '预占成功', 3: '拣货中', 4: '已出库', 5: '失败', 6: '已取消' };
const RES_STATUS: Record<number, string> = { 0: '初始化', 1: '预占成功', 2: '失败', 3: '已确认', 4: '已释放' };

async function loadDetail() {
  const id = Number(route.params.id);
  if (!id) return;
  loading.value = true;
  try {
    const res: any = await outboundDetail(id);
    const data = res.data ?? res;
    order.value = data.order ?? data;
    items.value = data.items ?? [];
    reservations.value = data.reservations ?? [];
  } catch (e: any) {
    message.error('加载失败: ' + (e.message ?? e));
  }
  loading.value = false;
}

watch(() => route.params.id, loadDetail, { immediate: true });

const itemColumns = [
  { title: '行号', dataIndex: 'lineNo', width: 60 },
  { title: 'SKU', dataIndex: 'skuId', width: 90 },
  { title: '请求数', dataIndex: 'requestQty', width: 80 },
  { title: '已预占', dataIndex: 'reservedQty', width: 80 },
  { title: '已拣货', dataIndex: 'pickedQty', width: 80 },
  { title: '已出库', dataIndex: 'shippedQty', width: 80 },
  { title: '状态', dataIndex: 'itemStatus', width: 80, customRender: ({ text }: any) => STATUS_TEXT[text] ?? text },
  { title: '批次', dataIndex: 'batchNo', width: 100 },
];

const resColumns = [
  { title: '预占单号', dataIndex: 'reservationNo', width: 180 },
  { title: 'SKU', dataIndex: 'skuId', width: 90 },
  { title: '请求数', dataIndex: 'requestQty', width: 80 },
  { title: '已预占', dataIndex: 'reservedQty', width: 80 },
  { title: '状态', dataIndex: 'reservationStatus', width: 100, customRender: ({ text }: any) => RES_STATUS[text] ?? text },
  { title: '过期时间', dataIndex: 'expireTime', width: 160 },
  { title: '确认时间', dataIndex: 'confirmTime', width: 160 },
  { title: '释放时间', dataIndex: 'releaseTime', width: 160 },
  { title: '幂等键', dataIndex: 'idempotentKey', width: 200 },
];
</script>

<template>
  <Page :auto-content-height="true">
    <a-spin :spinning="loading">
      <a-card title="出库单信息" style="margin-bottom: 16px">
        <a-descriptions :column="3" bordered size="small">
          <a-descriptions-item label="单号">{{ order.orderNo }}</a-descriptions-item>
          <a-descriptions-item label="业务单号">{{ order.bizNo }}</a-descriptions-item>
          <a-descriptions-item label="类型">{{ order.orderType }}</a-descriptions-item>
          <a-descriptions-item label="仓库ID">{{ order.warehouseId }}</a-descriptions-item>
          <a-descriptions-item label="货主ID">{{ order.ownerId }}</a-descriptions-item>
          <a-descriptions-item label="状态">
            <a-tag :color="order.orderStatus === 2 ? 'success' : order.orderStatus === 6 ? 'warning' : 'default'">
              {{ STATUS_TEXT[order.orderStatus] ?? order.orderStatus }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="明细行数">{{ order.totalItemCount }}</a-descriptions-item>
          <a-descriptions-item label="总数量">{{ order.totalQty }}</a-descriptions-item>
          <a-descriptions-item label="预占成功">{{ order.preOccupySuccess ? '是' : '否' }}</a-descriptions-item>
          <a-descriptions-item label="创建时间" :span="3">{{ order.createTime }}</a-descriptions-item>
        </a-descriptions>
      </a-card>

      <a-card title="出库明细" style="margin-bottom: 16px">
        <a-table :data-source="items" :columns="itemColumns" :pagination="false" size="small" bordered :row-key="(r:any) => r.id" />
      </a-card>

      <a-card title="预占记录">
        <a-table :data-source="reservations" :columns="resColumns" :pagination="false" size="small" bordered :row-key="(r:any) => r.id" />
      </a-card>

      <div style="margin-top: 16px">
        <a-button @click="router.back()">返回</a-button>
      </div>
    </a-spin>
  </Page>
</template>

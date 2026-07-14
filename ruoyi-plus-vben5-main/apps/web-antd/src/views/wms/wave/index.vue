<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';
import { Page } from '@vben/common-ui';
import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { waveList, waveDelete, waveAiSuggestion, waveCreateByRule } from '#/api/wms/wave';
import { ref } from 'vue';
import { message, Modal, Button, Space, Spin, InputNumber, Form, FormItem, Input, Textarea, Tag } from 'ant-design-vue';

const STATUS_MAP: Record<number, { color: string; text: string }> = {
  0: { color: 'default', text: '待执行' },
  1: { color: 'processing', text: '执行中' },
  2: { color: 'success', text: '已完成' },
  3: { color: 'error', text: '已取消' },
};

const formOptions: VbenFormProps = {
  schema: [
    { fieldName: 'warehouseId', label: '仓库ID', component: 'InputNumber' },
    { fieldName: 'waveStatus', label: '状态', component: 'Select', componentProps: { allowClear: true, options: Object.entries(STATUS_MAP).map(([v, { text }]) => ({ label: text, value: Number(v) })) } },
  ],
  commonConfig: { labelWidth: 70, componentProps: { allowClear: true } },
  wrapperClass: 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3',
};

const gridOptions: VxeGridProps = {
  columns: [
    { type: 'seq', width: 50, title: '#' },
    { field: 'waveNo', title: '波次号', width: 180 },
    { field: 'waveName', title: '波次名称', minWidth: 120 },
    { field: 'warehouseId', title: '仓库', width: 70 },
    { field: 'orderCount', title: '订单数', width: 80 },
    { field: 'totalQty', title: '总数量', width: 80 },
    { field: 'strategy', title: '策略', width: 90, slots: { default: 'strategy' } },
    { field: 'waveStatus', title: '状态', width: 90, slots: { default: 'waveStatus' } },
    { field: 'createTime', title: '创建时间', width: 160 },
    { field: 'action', title: '操作', width: 120, slots: { default: 'action' } },
  ],
  height: 'auto',
  pagerConfig: {},
  proxyConfig: {
    ajax: {
      query: async ({ page }, formValues = {}) => {
        return await waveList({ pageNum: page.currentPage, pageSize: page.pageSize, ...formValues });
      },
    },
  },
  rowConfig: { keyField: 'id' },
};

const [BasicTable, tableApi] = useVbenVxeGrid({ formOptions, gridOptions });

// 创建波次(规则引擎)
const createModalVisible = ref(false);
const createWarehouseId = ref(1);
const createMaxOrders = ref(20);

function openCreateModal() {
  createModalVisible.value = true;
}

async function handleCreateByRule() {
  if (!createWarehouseId.value) { message.warning('请填仓库ID'); return; }
  try {
    await waveCreateByRule(createWarehouseId.value, createMaxOrders.value);
    message.success('波次创建成功(规则引擎)');
    createModalVisible.value = false;
    tableApi.query();
  } catch (e: any) {
    message.error(e.message ?? '创建失败');
  }
}

// AI 建议(影子模式)
const aiLoading = ref(false);
const aiReport = ref('');
const aiModalVisible = ref(false);
const aiWarehouseId = ref(1);

function openAiModal() {
  aiModalVisible.value = true;
  aiLoading.value = false;
  aiReport.value = '';
}

async function handleAiSuggestion() {
  if (!aiWarehouseId.value) { message.warning('请填仓库ID'); return; }
  aiLoading.value = true;
  aiReport.value = '';
  try {
    const res: any = await waveAiSuggestion(aiWarehouseId.value);
    // 兼容: 拦截器可能返回 data 字段值 或 整个 response
    const text = res?.data ?? res;
    aiReport.value = typeof text === 'string' ? text : JSON.stringify(text, null, 2);
  } catch (e: any) {
    aiReport.value = 'AI 建议失败: ' + (e.message ?? e);
  }
  aiLoading.value = false;
}

function handleDelete(row: any) {
  Modal.confirm({
    title: '确认删除波次？',
    onOk: async () => {
      await waveDelete(row.id);
      message.success('删除成功');
      tableApi.query();
    },
  });
}
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="波次管理">
      <template #toolbar-tools>
        <Space>
          <Button type="primary" @click="openCreateModal">规则建波</Button>
          <Button @click="openAiModal">AI 影子建议</Button>
        </Space>
      </template>

      <template #strategy="{ row }">
        <Tag :color="row.strategy === 'AI_SHADOW' ? 'purple' : 'blue'">{{ row.strategy }}</Tag>
      </template>

      <template #waveStatus="{ row }">
        <Tag :color="(STATUS_MAP[row.waveStatus] ?? { color: 'default' }).color">
          {{ (STATUS_MAP[row.waveStatus] ?? { text: row.waveStatus }).text }}
        </Tag>
      </template>

      <template #action="{ row }">
        <Button type="link" size="small" danger @click="handleDelete(row)">删除</Button>
      </template>
    </BasicTable>

    <!-- 规则建波 Modal -->
    <Modal :open="createModalVisible" title="规则引擎创建波次" :width="400" @cancel="createModalVisible = false">
      <Form layout="vertical">
        <FormItem label="仓库ID" required><InputNumber v-model:value="createWarehouseId" :min="1" style="width: 100%" /></FormItem>
        <FormItem label="每波最大订单数"><InputNumber v-model:value="createMaxOrders" :min="1" style="width: 100%" /></FormItem>
        <FormItem label="说明">
          <Input :value="'规则: 按订单类型分组, 每组最多 ' + createMaxOrders + ' 单'" disabled />
        </FormItem>
      </Form>
      <template #footer>
        <Space>
          <Button @click="createModalVisible = false">取消</Button>
          <Button type="primary" @click="handleCreateByRule">创建</Button>
        </Space>
      </template>
    </Modal>

    <!-- AI 影子建议 Modal -->
    <Modal :open="aiModalVisible" title="AI 波次建议 (影子模式 - 不执行)" :width="720" :footer="null" @cancel="aiModalVisible = false">
      <Form layout="vertical">
        <FormItem label="仓库ID" required><InputNumber v-model:value="aiWarehouseId" :min="1" style="width: 200px" /></FormItem>
        <Button type="primary" :loading="aiLoading" @click="handleAiSuggestion">生成AI建议</Button>
      </Form>
      <Spin :spinning="aiLoading" tip="AI 正在分析订单并生成建议波次...">
        <div v-if="aiReport" style="white-space: pre-wrap; max-height: 500px; overflow-y: auto; margin-top: 16px; background: #fafafa; padding: 12px; border-radius: 4px;">
          {{ aiReport }}
        </div>
      </Spin>
      <div v-if="aiReport && !aiLoading" style="margin-top: 12px; color: #999;">
        ⚠️ 影子模式: AI只输出建议, 规则引擎拍板, AI决策权重=0
      </div>
    </Modal>
  </Page>
</template>

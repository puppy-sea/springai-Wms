<script setup lang="ts">
import type { VbenFormProps } from '@vben/common-ui';
import type { VxeGridProps } from '#/adapter/vxe-table';

import { Page } from '@vben/common-ui';
import { useVbenVxeGrid } from '#/adapter/vxe-table';
import { inventoryList } from '#/api/wms/inventory';
import { requestClient } from '#/api/request';
import { columns, querySchema } from './data';
import { ref } from 'vue';
import { Modal, Button, Space, Spin, TypographyParagraph } from 'ant-design-vue';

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
        return await inventoryList({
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

// AI 诊断
const aiLoading = ref(false);
const aiReport = ref('');
const aiModalVisible = ref(false);

async function handleAiDiagnose(row: any) {
  aiModalVisible.value = true;
  aiLoading.value = true;
  aiReport.value = '';
  try {
    const actual = row.availableQty ?? 0;
    const expected = actual;
    const res: any = await requestClient.post(
      `/wms/ai/diagnose?skuId=${row.skuId}&anomalyType=OVER_COUNT&actual=${actual}&expected=${expected}`,
      {},
      { timeout: 60000 },
    );
    const data = res?.data ?? res;
    aiReport.value = data?.rootCause || data?.rawResponse || JSON.stringify(data);
  } catch (e: any) {
    aiReport.value = 'AI 诊断失败: ' + (e.message ?? e);
  }
  aiLoading.value = false;
}
</script>

<template>
  <Page :auto-content-height="true">
    <BasicTable table-title="库存查询">
      <template #available="{ row }">
        <a-tag :color="(row.availableQty ?? 0) > 0 ? 'success' : 'error'">
          {{ row.availableQty ?? 0 }}
        </a-tag>
      </template>
      <template #action="{ row }">
        <Button type="link" size="small" @click="handleAiDiagnose(row)">AI 诊断</Button>
      </template>
    </BasicTable>

    <Modal
      :open="aiModalVisible"
      title="AI 库存异常归因诊断"
      :width="720"
      :footer="null"
      @cancel="aiModalVisible = false"
    >
      <Spin :spinning="aiLoading" tip="AI 正在查询流水/预占/补偿数据并诊断...">
        <div v-if="aiReport" style="white-space: pre-wrap; max-height: 500px; overflow-y: auto;">
          {{ aiReport }}
        </div>
      </Spin>
    </Modal>
  </Page>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { inboundCreate } from '#/api/wms/inbound';
import { message } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();

const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      warehouseId.value = 1;
      ownerId.value = 1;
      supplierId.value = undefined;
      orderType.value = 'PURCHASE';
      items.value = [{ productId: 1, skuId: 1, expectQty: 10, goodsStatus: 'GOOD', batchNo: '' }];
    }
  },
});

const warehouseId = ref(1);
const ownerId = ref(1);
const supplierId = ref<number | undefined>(undefined);
const orderType = ref('PURCHASE');
const items = ref([
  { productId: 1, skuId: 1, expectQty: 10, goodsStatus: 'GOOD', batchNo: '' },
]);

function addItem() {
  items.value.push({ productId: 1, skuId: 1, expectQty: 10, goodsStatus: 'GOOD', batchNo: '' });
}

function removeItem(index: number) {
  items.value.splice(index, 1);
}

async function handleSubmit() {
  if (!items.value.length) { message.warning('至少一条明细'); return; }
  await inboundCreate({
    warehouseId: warehouseId.value,
    ownerId: ownerId.value,
    supplierId: supplierId.value,
    orderType: orderType.value,
    items: items.value,
  });
  message.success('建单成功');
  drawerApi.close();
  emit('reload');
}
</script>

<template>
  <Drawer title="新建入库单" :width="680">
    <a-form layout="vertical">
      <a-row :gutter="16">
        <a-col :span="6">
          <a-form-item label="仓库ID" required>
            <a-input-number v-model:value="warehouseId" :min="1" style="width: 100%" />
          </a-form-item>
        </a-col>
        <a-col :span="6">
          <a-form-item label="货主ID" required>
            <a-input-number v-model:value="ownerId" :min="1" style="width: 100%" />
          </a-form-item>
        </a-col>
        <a-col :span="6">
          <a-form-item label="供应商ID">
            <a-input-number v-model:value="supplierId" :min="1" style="width: 100%" />
          </a-form-item>
        </a-col>
        <a-col :span="6">
          <a-form-item label="类型">
            <a-select v-model:value="orderType">
              <a-select-option value="PURCHASE">采购入库</a-select-option>
              <a-select-option value="TRANSFER">调拨入库</a-select-option>
              <a-select-option value="RETURN">退货入库</a-select-option>
            </a-select>
          </a-form-item>
        </a-col>
      </a-row>

      <div style="margin-bottom: 12px; display: flex; align-items: center; gap: 12px;">
        <span style="font-weight: 600;">入库明细</span>
        <a-button type="primary" size="small" @click="addItem">+ 添加行</a-button>
      </div>

      <div v-for="(item, index) in items" :key="index" style="display: flex; gap: 8px; margin-bottom: 8px; align-items: center;">
        <a-input-number v-model:value="item.productId" :min="1" size="small" style="width: 90px" placeholder="货品ID" />
        <a-input-number v-model:value="item.skuId" :min="1" size="small" style="width: 90px" placeholder="SKU ID" />
        <a-input-number v-model:value="item.expectQty" :min="1" size="small" style="width: 80px" placeholder="数量" />
        <a-input v-model:value="item.goodsStatus" size="small" style="width: 80px" placeholder="状态" />
        <a-input v-model:value="item.batchNo" size="small" style="width: 100px" placeholder="批次号" />
        <a-button type="link" size="small" danger @click="removeItem(index)">删除</a-button>
      </div>
    </a-form>

    <template #footer>
      <a-space>
        <a-button @click="drawerApi.close()">取消</a-button>
        <a-button type="primary" @click="handleSubmit">确定</a-button>
      </a-space>
    </template>
  </Drawer>
</template>

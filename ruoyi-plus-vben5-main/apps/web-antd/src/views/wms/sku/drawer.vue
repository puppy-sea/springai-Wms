<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { skuCreate, skuUpdate } from '#/api/wms/sku';
import { productAll } from '#/api/wms/product';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space, Select } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();
const products = ref<any[]>([]);
const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) { isEdit.value = true; const r = data.record;
        productId.value = r.productId; skuCode.value = r.skuCode ?? ''; skuName.value = r.skuName ?? '';
        modelNo.value = r.modelNo ?? ''; barcode.value = r.barcode ?? '';
        brandName.value = r.brandName ?? ''; unit.value = r.unit ?? '';
        status.value = r.status ?? 1; remark.value = r.remark ?? ''; editId.value = r.id;
      } else { isEdit.value = false;
        productId.value = null; skuCode.value = ''; skuName.value = ''; modelNo.value = '';
        barcode.value = ''; brandName.value = ''; unit.value = ''; status.value = 1; remark.value = ''; editId.value = null;
      }
      productAll().then((res: any) => { products.value = res || []; });
    }
  },
});
const isEdit = ref(false); const editId = ref<number | null>(null);
const productId = ref<number | null>(null); const skuCode = ref(''); const skuName = ref('');
const modelNo = ref(''); const barcode = ref(''); const brandName = ref('');
const unit = ref(''); const status = ref(1); const remark = ref('');

async function handleSubmit() {
  if (!productId.value) { message.warning('请选择货品'); return; }
  if (!skuName.value) { message.warning('请填写SKU名称'); return; }
  const data: Record<string, any> = { productId: productId.value, skuCode: skuCode.value || undefined, skuName: skuName.value, modelNo: modelNo.value || undefined, barcode: barcode.value || undefined, brandName: brandName.value || undefined, unit: unit.value || undefined, status: status.value, remark: remark.value || undefined };
  if (isEdit.value && editId.value) { data.id = editId.value; await skuUpdate(data); message.success('更新成功'); }
  else { await skuCreate(data); message.success('创建成功'); }
  drawerApi.close(); emit('reload');
}
</script>
<template>
  <Drawer :title="isEdit ? '编辑SKU' : '新增SKU'" :width="560">
    <Form layout="vertical">
      <FormItem label="货品" required><Select v-model:value="productId" :options="products.map((p: any) => ({ label: p.productName, value: p.id }))" /></FormItem>
      <FormItem label="SKU编码"><Input v-model:value="skuCode" placeholder="留空自动生成" /></FormItem>
      <FormItem label="SKU名称" required><Input v-model:value="skuName" /></FormItem>
      <FormItem label="型号"><Input v-model:value="modelNo" /></FormItem>
      <FormItem label="条码"><Input v-model:value="barcode" /></FormItem>
      <FormItem label="品牌"><Input v-model:value="brandName" /></FormItem>
      <FormItem label="单位"><Input v-model:value="unit" /></FormItem>
      <FormItem label="状态"><Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" /></FormItem>
      <FormItem label="备注"><Textarea v-model:value="remark" :rows="2" /></FormItem>
    </Form>
    <template #footer><Space><Button @click="drawerApi.close()">取消</Button><Button type="primary" @click="handleSubmit">确定</Button></Space></template>
  </Drawer>
</template>

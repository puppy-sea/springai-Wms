<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { productCreate, productUpdate } from '#/api/wms/product';
import { productCategoryAll } from '#/api/wms/product-category';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space, Select, InputNumber } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();
const categories = ref<any[]>([]);
const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) { isEdit.value = true; const r = data.record;
        productCode.value = r.productCode ?? ''; productName.value = r.productName ?? '';
        categoryId.value = r.categoryId ?? null; brandName.value = r.brandName ?? '';
        productType.value = r.productType ?? ''; unit.value = r.unit ?? '';
        shelfLifeDays.value = r.shelfLifeDays ?? 0; temperatureZone.value = r.temperatureZone ?? '';
        status.value = r.status ?? 1; remark.value = r.remark ?? ''; editId.value = r.id;
      } else { isEdit.value = false;
        productCode.value = ''; productName.value = ''; categoryId.value = null; brandName.value = '';
        productType.value = ''; unit.value = ''; shelfLifeDays.value = 0; temperatureZone.value = '';
        status.value = 1; remark.value = ''; editId.value = null;
      }
      productCategoryAll().then((res: any) => { categories.value = res || []; });
    }
  },
});
const isEdit = ref(false); const editId = ref<number | null>(null);
const productCode = ref(''); const productName = ref(''); const categoryId = ref<number | null>(null);
const brandName = ref(''); const productType = ref(''); const unit = ref('');
const shelfLifeDays = ref(0); const temperatureZone = ref(''); const status = ref(1); const remark = ref('');

async function handleSubmit() {
  if (!productName.value) { message.warning('请填写货品名称'); return; }
  const data: Record<string, any> = { productCode: productCode.value || undefined, productName: productName.value, categoryId: categoryId.value, brandName: brandName.value || undefined, productType: productType.value || undefined, unit: unit.value || undefined, shelfLifeDays: shelfLifeDays.value, temperatureZone: temperatureZone.value || undefined, status: status.value, remark: remark.value || undefined };
  if (isEdit.value && editId.value) { data.id = editId.value; await productUpdate(data); message.success('更新成功'); }
  else { await productCreate(data); message.success('创建成功'); }
  drawerApi.close(); emit('reload');
}
</script>
<template>
  <Drawer :title="isEdit ? '编辑货品' : '新增货品'" :width="560">
    <Form layout="vertical">
      <FormItem label="货品编码"><Input v-model:value="productCode" placeholder="留空自动生成" /></FormItem>
      <FormItem label="货品名称" required><Input v-model:value="productName" /></FormItem>
      <FormItem label="分类"><Select v-model:value="categoryId" :options="categories.map((c: any) => ({ label: c.categoryName, value: c.id }))" /></FormItem>
      <FormItem label="品牌"><Input v-model:value="brandName" /></FormItem>
      <FormItem label="类型"><Input v-model:value="productType" /></FormItem>
      <FormItem label="单位"><Input v-model:value="unit" /></FormItem>
      <FormItem label="保质期(天)"><InputNumber v-model:value="shelfLifeDays" :min="0" /></FormItem>
      <FormItem label="温层"><Select v-model:value="temperatureZone"><Select.Option value="常温">常温</Select.Option><Select.Option value="冷藏">冷藏</Select.Option><Select.Option value="冷冻">冷冻</Select.Option></Select></FormItem>
      <FormItem label="状态"><Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" /></FormItem>
      <FormItem label="备注"><Textarea v-model:value="remark" :rows="2" /></FormItem>
    </Form>
    <template #footer><Space><Button @click="drawerApi.close()">取消</Button><Button type="primary" @click="handleSubmit">确定</Button></Space></template>
  </Drawer>
</template>

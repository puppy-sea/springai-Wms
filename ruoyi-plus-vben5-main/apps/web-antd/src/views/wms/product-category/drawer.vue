<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { productCategoryCreate, productCategoryUpdate } from '#/api/wms/product-category';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space, InputNumber } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();
const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) { isEdit.value = true; const r = data.record;
        categoryCode.value = r.categoryCode ?? ''; categoryName.value = r.categoryName ?? '';
        parentId.value = r.parentId ?? 0; categoryLevel.value = r.categoryLevel ?? 1;
        sortOrder.value = r.sortOrder ?? 0; status.value = r.status ?? 1; remark.value = r.remark ?? ''; editId.value = r.id;
      } else { isEdit.value = false;
        categoryCode.value = ''; categoryName.value = ''; parentId.value = 0; categoryLevel.value = 1;
        sortOrder.value = 0; status.value = 1; remark.value = ''; editId.value = null;
      }
    }
  },
});
const isEdit = ref(false); const editId = ref<number | null>(null);
const categoryCode = ref(''); const categoryName = ref('');
const parentId = ref(0); const categoryLevel = ref(1); const sortOrder = ref(0); const status = ref(1); const remark = ref('');

async function handleSubmit() {
  if (!categoryName.value) { message.warning('请填写分类名称'); return; }
  const data: Record<string, any> = { categoryCode: categoryCode.value || undefined, categoryName: categoryName.value, parentId: parentId.value, categoryLevel: categoryLevel.value, sortOrder: sortOrder.value, status: status.value, remark: remark.value || undefined };
  if (isEdit.value && editId.value) { data.id = editId.value; await productCategoryUpdate(data); message.success('更新成功'); }
  else { await productCategoryCreate(data); message.success('创建成功'); }
  drawerApi.close(); emit('reload');
}
</script>
<template>
  <Drawer :title="isEdit ? '编辑分类' : '新增分类'" :width="500">
    <Form layout="vertical">
      <FormItem label="分类编码"><Input v-model:value="categoryCode" placeholder="留空自动生成" /></FormItem>
      <FormItem label="分类名称" required><Input v-model:value="categoryName" /></FormItem>
      <FormItem label="父分类ID"><InputNumber v-model:value="parentId" :min="0" /></FormItem>
      <FormItem label="层级"><InputNumber v-model:value="categoryLevel" :min="1" /></FormItem>
      <FormItem label="排序"><InputNumber v-model:value="sortOrder" :min="0" /></FormItem>
      <FormItem label="状态"><Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" /></FormItem>
      <FormItem label="备注"><Textarea v-model:value="remark" :rows="2" /></FormItem>
    </Form>
    <template #footer><Space><Button @click="drawerApi.close()">取消</Button><Button type="primary" @click="handleSubmit">确定</Button></Space></template>
  </Drawer>
</template>

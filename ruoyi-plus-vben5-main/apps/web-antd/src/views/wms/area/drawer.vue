<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { areaCreate, areaUpdate } from '#/api/wms/area';
import { warehouseAll } from '#/api/wms/warehouse';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space, Select, InputNumber } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();
const warehouses = ref<any[]>([]);
const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) { isEdit.value = true; const r = data.record;
        warehouseId.value = r.warehouseId; areaCode.value = r.areaCode ?? ''; areaName.value = r.areaName ?? '';
        areaType.value = r.areaType ?? ''; sortOrder.value = r.sortOrder ?? 0; status.value = r.status ?? 1; remark.value = r.remark ?? ''; editId.value = r.id;
      } else { isEdit.value = false;
        warehouseId.value = null; areaCode.value = ''; areaName.value = ''; areaType.value = ''; sortOrder.value = 0; status.value = 1; remark.value = ''; editId.value = null;
      }
      warehouseAll().then((res: any) => { warehouses.value = res || []; });
    }
  },
});
const isEdit = ref(false); const editId = ref<number | null>(null);
const warehouseId = ref<number | null>(null); const areaCode = ref(''); const areaName = ref('');
const areaType = ref(''); const sortOrder = ref(0); const status = ref(1); const remark = ref('');

async function handleSubmit() {
  if (!warehouseId.value) { message.warning('请选择仓库'); return; }
  if (!areaName.value) { message.warning('请填写库区名称'); return; }
  const data: Record<string, any> = { warehouseId: warehouseId.value, areaCode: areaCode.value || undefined, areaName: areaName.value, areaType: areaType.value || undefined, sortOrder: sortOrder.value, status: status.value, remark: remark.value || undefined };
  if (isEdit.value && editId.value) { data.id = editId.value; await areaUpdate(data); message.success('更新成功'); }
  else { await areaCreate(data); message.success('创建成功'); }
  drawerApi.close(); emit('reload');
}
</script>
<template>
  <Drawer :title="isEdit ? '编辑库区' : '新增库区'" :width="500">
    <Form layout="vertical">
      <FormItem label="仓库" required><Select v-model:value="warehouseId" :options="warehouses.map((w: any) => ({ label: w.warehouseName, value: w.id }))" /></FormItem>
      <FormItem label="库区编码"><Input v-model:value="areaCode" placeholder="留空自动生成" /></FormItem>
      <FormItem label="库区名称" required><Input v-model:value="areaName" /></FormItem>
      <FormItem label="库区类型"><Input v-model:value="areaType" /></FormItem>
      <FormItem label="排序"><InputNumber v-model:value="sortOrder" :min="0" /></FormItem>
      <FormItem label="状态"><Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" /></FormItem>
      <FormItem label="备注"><Textarea v-model:value="remark" :rows="2" /></FormItem>
    </Form>
    <template #footer><Space><Button @click="drawerApi.close()">取消</Button><Button type="primary" @click="handleSubmit">确定</Button></Space></template>
  </Drawer>
</template>

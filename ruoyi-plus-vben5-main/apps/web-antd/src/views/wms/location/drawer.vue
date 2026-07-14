<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { locationCreate, locationUpdate } from '#/api/wms/location';
import { warehouseAll } from '#/api/wms/warehouse';
import { areaAll } from '#/api/wms/area';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space, Select, InputNumber } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();
const warehouses = ref<any[]>([]); const areas = ref<any[]>([]);
const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) { isEdit.value = true; const r = data.record;
        warehouseId.value = r.warehouseId; areaId.value = r.areaId; locationCode.value = r.locationCode ?? '';
        locationName.value = r.locationName ?? ''; locationType.value = r.locationType ?? '';
        capacity.value = r.capacity ?? 0; pickPriority.value = r.pickPriority ?? 0; status.value = r.status ?? 1; editId.value = r.id;
      } else { isEdit.value = false;
        warehouseId.value = null; areaId.value = null; locationCode.value = ''; locationName.value = '';
        locationType.value = ''; capacity.value = 0; pickPriority.value = 0; status.value = 1; editId.value = null;
      }
      warehouseAll().then((res: any) => { warehouses.value = res || []; });
      areaAll().then((res: any) => { areas.value = res || []; });
    }
  },
});
const isEdit = ref(false); const editId = ref<number | null>(null);
const warehouseId = ref<number | null>(null); const areaId = ref<number | null>(null);
const locationCode = ref(''); const locationName = ref(''); const locationType = ref('');
const capacity = ref(0); const pickPriority = ref(0); const status = ref(1);

async function handleSubmit() {
  if (!warehouseId.value) { message.warning('请选择仓库'); return; }
  if (!areaId.value) { message.warning('请选择库区'); return; }
  if (!locationCode.value) { message.warning('请填写库位编码'); return; }
  const data: Record<string, any> = { warehouseId: warehouseId.value, areaId: areaId.value, locationCode: locationCode.value, locationName: locationName.value || undefined, locationType: locationType.value || undefined, capacity: capacity.value, pickPriority: pickPriority.value, status: status.value };
  if (isEdit.value && editId.value) { data.id = editId.value; await locationUpdate(data); message.success('更新成功'); }
  else { await locationCreate(data); message.success('创建成功'); }
  drawerApi.close(); emit('reload');
}
</script>
<template>
  <Drawer :title="isEdit ? '编辑库位' : '新增库位'" :width="500">
    <Form layout="vertical">
      <FormItem label="仓库" required><Select v-model:value="warehouseId" :options="warehouses.map((w: any) => ({ label: w.warehouseName, value: w.id }))" /></FormItem>
      <FormItem label="库区" required><Select v-model:value="areaId" :options="areas.map((a: any) => ({ label: a.areaName, value: a.id }))" /></FormItem>
      <FormItem label="库位编码" required><Input v-model:value="locationCode" /></FormItem>
      <FormItem label="库位名称"><Input v-model:value="locationName" /></FormItem>
      <FormItem label="类型"><Input v-model:value="locationType" /></FormItem>
      <FormItem label="容量"><InputNumber v-model:value="capacity" :min="0" /></FormItem>
      <FormItem label="拣货优先级"><InputNumber v-model:value="pickPriority" :min="0" /></FormItem>
      <FormItem label="状态"><Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" /></FormItem>
    </Form>
    <template #footer><Space><Button @click="drawerApi.close()">取消</Button><Button type="primary" @click="handleSubmit">确定</Button></Space></template>
  </Drawer>
</template>

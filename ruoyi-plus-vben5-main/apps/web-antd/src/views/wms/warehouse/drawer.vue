<script setup lang="ts">
import { ref } from 'vue';
import { useVbenDrawer } from '@vben/common-ui';
import { warehouseCreate, warehouseUpdate } from '#/api/wms/warehouse';
import { message, Form, FormItem, Input, Textarea, Switch, Button, Space } from 'ant-design-vue';

const emit = defineEmits<{ reload: [] }>();

const [Drawer, drawerApi] = useVbenDrawer({
  onOpenChange: (isOpen) => {
    if (isOpen) {
      const data = drawerApi.getData?.() ?? {};
      if (data.record) {
        isEdit.value = true;
        const r = data.record;
        warehouseCode.value = r.warehouseCode ?? '';
        warehouseName.value = r.warehouseName ?? '';
        warehouseType.value = r.warehouseType ?? '';
        principal.value = r.principal ?? '';
        phone.value = r.phone ?? '';
        address.value = r.address ?? '';
        remark.value = r.remark ?? '';
        status.value = r.status ?? 1;
        editId.value = r.id;
      } else {
        isEdit.value = false;
        warehouseCode.value = '';
        warehouseName.value = '';
        warehouseType.value = '';
        principal.value = '';
        phone.value = '';
        address.value = '';
        remark.value = '';
        status.value = 1;
        editId.value = null;
      }
    }
  },
});

const isEdit = ref(false);
const editId = ref<number | null>(null);
const warehouseCode = ref('');
const warehouseName = ref('');
const warehouseType = ref('');
const principal = ref('');
const phone = ref('');
const address = ref('');
const remark = ref('');
const status = ref(1);

async function handleSubmit() {
  if (!warehouseName.value) { message.warning('请填写仓库名称'); return; }
  const data: Record<string, any> = {
    warehouseCode: warehouseCode.value || undefined,
    warehouseName: warehouseName.value,
    warehouseType: warehouseType.value || undefined,
    principal: principal.value || undefined,
    phone: phone.value || undefined,
    address: address.value || undefined,
    remark: remark.value || undefined,
    status: status.value,
  };
  if (isEdit.value && editId.value) {
    data.id = editId.value;
    await warehouseUpdate(data);
    message.success('更新成功');
  } else {
    await warehouseCreate(data);
    message.success('创建成功');
  }
  drawerApi.close();
  emit('reload');
}
</script>

<template>
  <Drawer :title="isEdit ? '编辑仓库' : '新增仓库'" :width="560">
    <Form layout="vertical">
      <FormItem label="仓库编码">
        <Input v-model:value="warehouseCode" placeholder="留空自动生成" />
      </FormItem>
      <FormItem label="仓库名称" required>
        <Input v-model:value="warehouseName" placeholder="请输入仓库名称" />
      </FormItem>
      <FormItem label="仓库类型">
        <Input v-model:value="warehouseType" placeholder="中心仓/前置仓" />
      </FormItem>
      <FormItem label="负责人">
        <Input v-model:value="principal" />
      </FormItem>
      <FormItem label="电话">
        <Input v-model:value="phone" />
      </FormItem>
      <FormItem label="地址">
        <Textarea v-model:value="address" :rows="2" />
      </FormItem>
      <FormItem label="状态">
        <Switch :checked="status === 1" @change="(v: boolean) => status = v ? 1 : 0" />
      </FormItem>
      <FormItem label="备注">
        <Textarea v-model:value="remark" :rows="2" />
      </FormItem>
    </Form>
    <template #footer>
      <Space>
        <Button @click="drawerApi.close()">取消</Button>
        <Button type="primary" @click="handleSubmit">确定</Button>
      </Space>
    </template>
  </Drawer>
</template>

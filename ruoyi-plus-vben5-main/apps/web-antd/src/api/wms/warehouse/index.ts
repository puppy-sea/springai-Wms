import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Warehouse {
  id: number;
  warehouseName?: string;
  warehouseId?: number;
  status?: number;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/warehouse/list',
  all = '/wms/warehouse/all',
  crud = '/wms/warehouse',
}

export function warehouseList(params?: PageQuery & { warehouseName?: string; warehouseId?: number; status?: number }) {
  return requestClient.get<PageResult<Warehouse>>(Api.list, { params });
}

export function warehouseAll() {
  return requestClient.get<Warehouse[]>(Api.all);
}

export function warehouseCreate(data: Partial<Warehouse>) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function warehouseUpdate(data: Warehouse) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function warehouseDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Area {
  id: number;
  areaName?: string;
  warehouseId?: number;
  status?: number;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/area/list',
  all = '/wms/area/all',
  crud = '/wms/area',
}

export function areaList(params?: PageQuery & { areaName?: string; warehouseId?: number; status?: number }) {
  return requestClient.get<PageResult<Area>>(Api.list, { params });
}

export function areaAll() {
  return requestClient.get<Area[]>(Api.all);
}

export function areaCreate(data: Partial<Area>) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function areaUpdate(data: Area) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function areaDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Location {
  id: number;
  locationCode?: string;
  warehouseId?: number;
  status?: number;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/location/list',
  all = '/wms/location/all',
  crud = '/wms/location',
}

export function locationList(params?: PageQuery & { locationCode?: string; warehouseId?: number; status?: number }) {
  return requestClient.get<PageResult<Location>>(Api.list, { params });
}

export function locationAll() {
  return requestClient.get<Location[]>(Api.all);
}

export function locationCreate(data: Partial<Location>) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function locationUpdate(data: Location) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function locationDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

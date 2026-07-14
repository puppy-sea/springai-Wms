import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Sku {
  id: number;
  skuCode?: string;
  productId?: number;
  status?: number;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/sku/list',
  all = '/wms/sku/all',
  crud = '/wms/sku',
}

export function skuList(params?: PageQuery & { skuCode?: string; productId?: number; status?: number }) {
  return requestClient.get<PageResult<Sku>>(Api.list, { params });
}

export function skuAll() {
  return requestClient.get<Sku[]>(Api.all);
}

export function skuCreate(data: Partial<Sku>) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function skuUpdate(data: Sku) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function skuDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

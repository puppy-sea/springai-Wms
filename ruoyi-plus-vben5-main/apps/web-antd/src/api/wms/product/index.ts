import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Product {
  id: number;
  productName?: string;
  categoryId?: number;
  status?: number;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/product/list',
  all = '/wms/product/all',
  crud = '/wms/product',
}

export function productList(params?: PageQuery & { productName?: string; categoryId?: number; status?: number }) {
  return requestClient.get<PageResult<Product>>(Api.list, { params });
}

export function productAll() {
  return requestClient.get<Product[]>(Api.all);
}

export function productCreate(data: Partial<Product>) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function productUpdate(data: Product) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function productDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

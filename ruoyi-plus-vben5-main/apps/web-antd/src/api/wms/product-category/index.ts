import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface ProductCategory {
  id: number;
  [key: string]: any;
}

enum Api {
  list = '/wms/product-category/list',
  all = '/wms/product-category/all',
  crud = '/wms/product-category',
}

export function productCategoryList(params?: PageQuery & Record<string, any>) {
  return requestClient.get<PageResult<any>>(Api.list, { params });
}

export function productCategoryAll() {
  return requestClient.get<any[]>(Api.all);
}

export function productCategoryCreate(data: any) {
  return requestClient.postWithMsg<number>(Api.crud, data);
}

export function productCategoryUpdate(data: any) {
  return requestClient.putWithMsg(Api.crud, data);
}

export function productCategoryDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.crud}/${id}`);
}

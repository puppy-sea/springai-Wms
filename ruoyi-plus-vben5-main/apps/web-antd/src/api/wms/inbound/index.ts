import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface InboundOrder {
  id: number;
  orderNo: string;
  bizNo: string;
  orderType: string;
  warehouseId: number;
  ownerId: number;
  supplierId?: number;
  orderStatus: number;
  totalItemCount: number;
  totalQty: number;
  createTime: string;
}

enum Api {
  list = '/wms/inbound/list',
  detail = '/wms/inbound',
  create = '/wms/inbound',
}

export function inboundList(params?: PageQuery & { orderNo?: string; orderStatus?: number }) {
  return requestClient.get<PageResult<InboundOrder>>(Api.list, { params });
}

export function inboundDetail(id: number) {
  return requestClient.get<{ data: any }>(`${Api.detail}/${id}`);
}

export function inboundCreate(data: {
  warehouseId: number;
  ownerId: number;
  supplierId?: number;
  orderType?: string;
  items: { productId: number; skuId: number; expectQty: number; goodsStatus?: string; batchNo?: string }[];
}) {
  return requestClient.postWithMsg<number>(Api.create, data);
}

export function inboundReceive(id: number, businessNo?: string) {
  return requestClient.postWithMsg(`${Api.detail}/${id}/receive?businessNo=${businessNo ?? 'UI'}`);
}

export function inboundPutaway(orderId: number, itemId: number, locationId: number) {
  return requestClient.postWithMsg(`${Api.detail}/${orderId}/putaway/${itemId}?locationId=${locationId}`);
}

import type { PageQuery, PageResult } from '#/api/common';

import { requestClient } from '#/api/request';

export interface Reservation {
  id: number;
  reservationNo: string;
  bizNo: string;
  orderId: number;
  orderNo: string;
  orderItemId?: number;
  warehouseId: number;
  ownerId: number;
  productId: number;
  skuId: number;
  goodsStatus: string;
  requestQty: number;
  reservedQty: number;
  reservationStatus: number;
  version: number;
  idempotentKey: string;
  expireTime?: string;
  confirmTime?: string;
  releaseTime?: string;
  revertApplied: number;
  releaseEventId?: string;
  lastOp?: string;
  createTime: string;
}

enum Api {
  reservationList = '/wms/reservation/list',
}

export function reservationList(params?: PageQuery & {
  orderId?: number;
  reservationStatus?: number;
}) {
  return requestClient.get<PageResult<Reservation>>(Api.reservationList, { params });
}

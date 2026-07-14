import type { PageQuery, PageResult } from '#/api/common';

import { requestClient } from '#/api/request';

export interface InventoryDetail {
  id: number;
  inventoryId: number;
  warehouseId: number;
  ownerId: number;
  productId: number;
  skuId: number;
  locationId: number;
  batchNo?: string;
  productionDate?: string;
  expiryDate?: string;
  goodsStatus: string;
  totalQty: number;
  availableQty: number;
  lockedQty: number;
  frozenQty: number;
  occupyStatus: number;
  version: number;
  status: number;
  createTime: string;
}

enum Api {
  detailList = '/wms/inventory-detail/list',
}

export function inventoryDetailList(params?: PageQuery & {
  skuId?: number;
  warehouseId?: number;
  locationId?: number;
  batchNo?: string;
  occupyStatus?: number;
}) {
  return requestClient.get<PageResult<InventoryDetail>>(Api.detailList, { params });
}

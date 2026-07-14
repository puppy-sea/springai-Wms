import type { PageQuery, PageResult } from '#/api/common';
import type { Inventory } from './model';

import { requestClient } from '#/api/request';

enum Api {
  inventoryList = '/wms/inventory/list',
}

/** 库存列表 */
export function inventoryList(params?: PageQuery & {
  skuId?: number;
  warehouseId?: number;
  ownerId?: number;
}) {
  return requestClient.get<PageResult<Inventory>>(Api.inventoryList, { params });
}

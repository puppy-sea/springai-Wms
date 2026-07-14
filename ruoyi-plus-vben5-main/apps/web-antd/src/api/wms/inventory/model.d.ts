/** 库存汇总 */
export interface Inventory {
  id: number;
  warehouseId: number;
  ownerId: number;
  productId: number;
  skuId: number;
  goodsStatus: string;
  totalQty: number;
  availableQty: number;
  lockedQty: number;
  frozenQty: number;
  version: number;
  status: number;
  updateTime: string;
}

/** 出库单 + 明细 */
export interface OutboundOrder {
  id: number;
  orderNo: string;
  bizNo: string;
  orderType: string;
  warehouseId: number;
  ownerId: number;
  customerId?: number;
  sourceSystem?: string;
  sourceOrderNo?: string;
  orderStatus: number;
  totalItemCount: number;
  totalQty: number;
  preOccupySuccess: number;
  remark?: string;
  createTime: string;
  items?: OutboundItem[];
}

export interface OutboundItem {
  id: number;
  orderId: number;
  orderNo: string;
  lineNo: number;
  productId: number;
  skuId: number;
  goodsStatus?: string;
  requestQty: number;
  reservedQty: number;
  pickedQty: number;
  shippedQty: number;
  itemStatus: number;
  batchNo?: string;
}

/** 建单 BO */
export interface OutboundOrderCreateParam {
  warehouseId: number;
  ownerId: number;
  customerId?: number;
  orderType?: string;
  sourceSystem?: string;
  sourceOrderNo?: string;
  items: {
    productId: number;
    skuId: number;
    categoryId?: number;
    goodsStatus?: string;
    requestQty: number;
    batchNo?: string;
  }[];
}

/** 预占/确认/释放 请求 */
export interface ReserveParam {
  orderId: number;
  orderNo: string;
  warehouseId: number;
  ownerId: number;
  businessNo: string;
  expireSeconds?: number;
  lines: {
    orderItemId: number;
    productId: number;
    skuId: number;
    categoryId?: number;
    goodsStatus?: string;
    qty: number;
  }[];
}

export interface ConfirmParam {
  orderId: number;
  businessNo: string;
}

export interface ReleaseParam {
  orderId: number;
  businessNo: string;
  reason?: string;
}

/** 出库单状态字典 (0新建 1预占中 2预占成功 3拣货中 4已出库 5失败 6已取消) */
// NOTE: ORDER_STATUS_OPTIONS 已移至 index.ts (运行时值不能放 .d.ts)

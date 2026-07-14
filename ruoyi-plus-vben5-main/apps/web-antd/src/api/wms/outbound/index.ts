import type { PageQuery, PageResult } from '#/api/common';
import type {
  ConfirmParam,
  OutboundOrder,
  OutboundOrderCreateParam,
  ReleaseParam,
  ReserveParam,
} from './model';

import { requestClient } from '#/api/request';

/** 出库单状态字典 (0新建 1预占中 2预占成功 3拣货中 4已出库 5失败 6已取消) */
export const ORDER_STATUS_OPTIONS = [
  { label: '新建', value: 0 },
  { label: '预占中', value: 1 },
  { label: '预占成功', value: 2 },
  { label: '拣货中', value: 3 },
  { label: '已出库', value: 4 },
  { label: '失败', value: 5 },
  { label: '已取消', value: 6 },
];

enum Api {
  outboundList = '/wms/outbound/list',
  outboundDetail = '/wms/outbound',
  outboundCreate = '/wms/outbound',
  reserve = '/wms/reservation/reserve',
  confirm = '/wms/reservation/confirm',
  release = '/wms/reservation/release',
}

/** 出库单列表 */
export function outboundList(params?: PageQuery & {
  orderNo?: string;
  orderStatus?: number;
  warehouseId?: number;
}) {
  return requestClient.get<PageResult<OutboundOrder>>(Api.outboundList, { params });
}

/** 出库单详情(含明细) */
export function outboundDetail(id: number) {
  return requestClient.get<{ data: OutboundOrder }>(`${Api.outboundDetail}/${id}`);
}

/** 建单 */
export function outboundCreate(data: OutboundOrderCreateParam) {
  return requestClient.postWithMsg<number>(Api.outboundCreate, data);
}

/** 预占 */
export function reserve(data: ReserveParam) {
  return requestClient.postWithMsg(Api.reserve, data);
}

/** 确认 */
export function confirm(data: ConfirmParam) {
  return requestClient.postWithMsg(Api.confirm, data);
}

/** 释放 */
export function release(data: ReleaseParam) {
  return requestClient.postWithMsg(Api.release, data);
}

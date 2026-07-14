import type { PageQuery, PageResult } from '#/api/common';
import { requestClient } from '#/api/request';

export interface Wave {
  id: number;
  waveNo: string;
  waveName?: string;
  warehouseId: number;
  waveStatus: number;
  orderCount: number;
  totalQty: number;
  strategy: string;
  aiSuggestion?: string;
  remark?: string;
  createTime?: string;
  [key: string]: any;
}

enum Api {
  list = '/wms/wave/list',
  detail = '/wms/wave',
  createByRule = '/wms/wave/create-by-rule',
  aiSuggestion = '/wms/wave/ai-suggestion',
  compare = '/wms/wave/compare',
}

export function waveList(params?: PageQuery & { warehouseId?: number; waveStatus?: number }) {
  return requestClient.get<PageResult<Wave>>(Api.list, { params });
}

export function waveDetail(id: number) {
  return requestClient.get<any>(`${Api.detail}/${id}`);
}

export function waveCreateByRule(warehouseId: number, maxOrdersPerWave?: number) {
  return requestClient.postWithMsg<any>(`${Api.createByRule}?warehouseId=${warehouseId}&maxOrdersPerWave=${maxOrdersPerWave ?? 20}`);
}

export function waveAiSuggestion(warehouseId: number) {
  return requestClient.post<string>(`${Api.aiSuggestion}?warehouseId=${warehouseId}`, {}, { timeout: 60000 });
}

export function waveCompare(warehouseId: number, maxOrdersPerWave?: number) {
  return requestClient.post<any>(`${Api.compare}?warehouseId=${warehouseId}&maxOrdersPerWave=${maxOrdersPerWave ?? 20}`, {}, { timeout: 60000 });
}

export function waveUpdate(data: Wave) {
  return requestClient.putWithMsg(Api.detail, data);
}

export function waveDelete(id: number) {
  return requestClient.deleteWithMsg(`${Api.detail}/${id}`);
}

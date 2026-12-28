import type { Item } from '../../types'

export const rxQueue = {
  REVIEW: '待审方', PREPARING: '待调配', CHECKING: '待复核', READY: '待发药',
}
export const rxLabels = {
  ...rxQueue, ISSUED: '已开立', DISPENSED: '已发药', RETURNED: '已退药',
  REFUNDED: '已退费', VOID: '已作废', REJECTED: '审方驳回', REPLACED: '已重开', CLOSED: '已处理 · 不重开',
}
export const unresolved = (o: Item) => o.kind === 'RX' && o.orderState === 'REFUNDED' &&
  o.document?.decision === 'REJECTED' && o.rxStage !== 'CLOSED' && o.rxStage !== 'REPLACED'
export function duplicate(orders: Item[], drugId: number) {
  return orders.filter(o => o.kind === 'RX' && o.itemId === drugId &&
    ['PAID', 'UNPAID', 'DONE'].includes(o.orderState))
}
export function rxDecision(o: Item) {
  if (o.rxStage === 'REPLACED') return '已重开为处方 #' + o.replacedById + '，原方不再取药'
  if (o.rxStage === 'CLOSED') return '医生确认不重开 · ' + (o.resolution || '请向原诊室核对')
  if (o.replacesId) return '关联原驳回处方 #' + o.replacesId
  return ''
}

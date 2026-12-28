import type { Item, ServiceItem } from './types'

// Item name and price are preserved on the receipt. The physical desk can move.
export function destination(item: Item, catalog: readonly ServiceItem[]) {
  if (item.kind === 'RX') return '1F · 门诊药房'
  return catalog.find((d) => d.id === item.itemId && d.kind === item.kind)?.destination?.trim() || ''
}
export function destinationHint(item: Item, catalog: readonly ServiceItem[]) {
  const address = destination(item, catalog)
  if (!address) return '请向导诊台确认地点'
  return item.kind === 'RX' ? '请到一楼药房取药' : '前往 ' + address
}

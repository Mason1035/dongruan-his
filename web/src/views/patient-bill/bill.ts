import type { Item, Receipt, Visit } from '../../types'
import { formatFen } from '../../amount.ts'

export { formatFen }

type Row = Receipt & { payState?: string | null }
const channels = { WECHAT: '微信支付', ALIPAY: '支付宝', CASH: '窗口现金', LEGACY: '历史收款' }
const kinds = { CHECK: '检查', LAB: '检验', TREAT: '处置', RX: '处方' }

const time = (r: Row) => r.createdAt?.replace('T', ' ').slice(0, 19) || '时间待确认'
const channel = (r: Row) => channels[r.payChannel] ?? '其他渠道'
const byTime = (a: Row, b: Row) => (a.createdAt || '').localeCompare(b.createdAt || '') || a.id - b.id
const sourceRef = (r: Row) => r.tradeNo?.trim() || 'LEGACY-' + r.id
const clean = (s?: string) => s?.replace(/\s+/g, ' ').trim()
const sum = (rows: Row[]) => rows.reduce((total, r) => total + r.amount, 0)

function amounts(paidFen: number, refundedFen: number) {
  const netFen = paidFen - refundedFen
  return {
    paidFen, refundedFen, netFen,
    paidText: formatFen(paidFen), refundedText: formatFen(refundedFen), netText: formatFen(netFen),
  }
}

function status(paid: number, refunded: number): { status: 'PAID' | 'FULL_REFUND' | 'PARTIAL_REFUND'; statusText: string } {
  if (!refunded) return { status: 'PAID', statusText: '已支付' }
  if (paid === refunded) return { status: 'FULL_REFUND', statusText: '已全额退' }
  return { status: 'PARTIAL_REFUND', statusText: '部分退款' }
}

function refundLine(r: Row) {
  return {
    method: clean(r.method) || '退款',
    amountText: formatFen(r.amount),
    channelText: channel(r) + '（模拟原路退回）',
    timeText: time(r),
  }
}

function mergedSummary(count: number, paid: number, refunded: number, returnedItems: number) {
  const base = '这次合并支付含 ' + count + ' 个项目，共 ' + formatFen(paid)
  if (!refunded) return base
  if (refunded === paid) return base + '，已全部退回'
  return base + '，其中已退 ' + returnedItems + ' 项 ' + formatFen(refunded) + '，实付 ' + formatFen(paid - refunded)
}

// 费用详情只提供成功的收退款流水。未付项目由就医清单展示，不参与本次计算。
export function buildPatientBill(
  visit: Pick<Visit, 'id' | 'patientId'>,
  receipts: readonly Row[],
  orders: readonly Item[],
) {
  const items = new Map(orders.filter(o => o.registerId === visit.id).map(o => [o.id, o]))
  const title = (r: Row) => r.orderId === 0
    ? (r.amount > 0 && r.method?.includes('补差') ? '挂号费 · 改约补差' : '挂号费')
    : clean(r.itemName) || clean(items.get(r.orderId)?.itemName) || '门诊项目'

  const rows = receipts.filter(r => r.registerId === visit.id && Number.isSafeInteger(r.amount) &&
    r.amount !== 0 && (r.payState == null || r.payState === 'SUCCESS')).sort(byTime)
  const payments = rows.filter(r => r.amount > 0)
  const refunds = rows.filter(r => r.amount < 0)
  const total = amounts(sum(payments), Math.abs(sum(refunds)))

  // 先按原单关联每次退款，再按合并付款单归组。合并单号不能充当原收款单号。
  const sources = new Map<string, Row | null>()
  const groups = new Map<string, Row[]>()
  for (const row of payments) {
    const ref = sourceRef(row)
    sources.set(ref, sources.has(ref) ? null : row)
    const bundle = row.bundleNo?.trim()
    const k = bundle ? 'bundle:' + bundle : 'single:' + row.id
    const group = groups.get(k) ?? []
    group.push(row)
    groups.set(k, group)
  }

  const credits = new Map<Row, Row[]>()
  const unresolved = new Map<Row, string>()
  for (const refund of refunds) {
    const ref = refund.originalNo?.trim()
    const paid = ref && sources.get(ref)
    if (!paid) {
      unresolved.set(refund, ref ? '找不到唯一的原收款记录' : '缺少原收款单号')
    } else if (paid.orderId !== refund.orderId || !paid.payChannel || paid.payChannel !== refund.payChannel) {
      unresolved.set(refund, '退款的项目或渠道与原单不符')
    } else {
      const list = credits.get(paid) ?? []
      list.push(refund)
      credits.set(paid, list)
    }
  }
  // 若多条退款合计超出原单，保留账面合计，不凭发生时间决定哪一笔正确。
  for (const [paid, list] of credits) {
    if (-sum(list) <= paid.amount) continue
    for (const row of list) unresolved.set(row, '同一原单的退款合计超过付款金额')
    credits.delete(paid)
  }
  const unmatchedRefunds = [...unresolved].map(([row, reason]) => ({
    ...refundLine(row), title: title(row), reason, channelText: channel(row) + '（模拟）',
    hint: '已计入退款合计，请向收费窗口核对。',
  }))

  const line = (paid: Row) => {
    const list = credits.get(paid) ?? []
    const refunded = Math.abs(sum(list))
    const order = items.get(paid.orderId)
    return {
      title: title(paid),
      kindText: paid.orderId === 0 ? '挂号' : order ? kinds[order.kind] : '项目',
      ...amounts(paid.amount, refunded), ...status(paid.amount, refunded),
      refunds: list.map(refundLine),
    }
  }
  const entries = Array.from(groups.values(), (group, index) => {
    const first = group[0]!
    const isMerged = group.length > 1
    const details = [...group].sort((a, b) => a.orderId - b.orderId).map(line)
    const paid = sum(group)
    const refunded = details.reduce((n, item) => n + item.refundedFen, 0)
    const returnedItems = details.filter(item => item.refundedFen > 0).length
    const latest = group.flatMap(row => [row, ...(credits.get(row) ?? [])]).sort(byTime).at(-1)!
    const entry = {
      key: 'payment-' + index,
      isMerged, itemCount: details.length,
      title: isMerged ? '门诊合并支付' : title(first),
      channelText: (group.every(r => r.payChannel === first.payChannel) ? channel(first) : '多渠道合并') + '（模拟）',
      timeText: time(first),
      ...amounts(paid, refunded), ...status(paid, refunded),
      summary: isMerged ? mergedSummary(group.length, paid, refunded, returnedItems) : '',
      items: isMerged ? details : [],
      refunds: isMerged ? [] : details[0]!.refunds,
    }
    return { entry, latest }
  }).sort((a, b) => byTime(b.latest, a.latest)).map(({ entry }) => entry)

  const mergedGroupCount = entries.filter(e => e.isMerged).length
  const overallStatus = total.netFen < 0 ? 'REFUND_ONLY'
    : unmatchedRefunds.length ? 'CHECK_REQUIRED'
    : !payments.length ? 'NO_RECEIPTS' : status(total.paidFen, total.refundedFen).status
  const [statusText, headline] = ({
    REFUND_ONLY: ['退款待核对', '退款超过收款，请到收费窗口核对。'],
    CHECK_REQUIRED: ['退款待核对', '以下退款尚未核清原单，请到收费窗口核对。'],
    NO_RECEIPTS: ['暂无已入账费用', '待付、取消和失败的订单不计入费用。'],
    FULL_REFUND: ['已全额退款', '本次已支付的费用全部退回。'],
    PARTIAL_REFUND: ['部分退款', '实付金额已扣除退款。'],
    PAID: ['已支付', mergedGroupCount ? '合并支付按付款笔数统计，可展开查看项目。' : ''],
  } as const)[overallStatus]
  return {
    ...total, overallStatus, statusText, headline,
    paymentCount: entries.length, refundCount: refunds.length, mergedGroupCount,
    entries, unmatchedRefunds,
  }
}


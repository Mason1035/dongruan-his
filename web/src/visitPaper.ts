import type { Detail, Visit, Doctor } from './types'
import type { Paper, PaperRow } from './paper'
import { money, vid, states, ticket } from './utils'
import { channels } from './payments'
import { slotText } from './appointments'

export function visitPaper(item: Visit, doctor?: Doctor): Paper {
  return {
    title: '门诊挂号凭证',
    subtitle: '就诊号  ' + vid(item.id) + '    /    ' + states[item.visitState],
    rows: [
      ['就诊人', item.realName],
      ['就诊时间', item.visitDay + '  ' + slotText(item.slotCode)],
      ['就诊地点', [doctor?.department, doctor?.room].filter(Boolean).join('  ')],
      ['接诊医生', doctor?.name || '待确认'],
      ['候诊号', ticket(item.queueNo)],
      ['挂号费', money(item.registrationFee)],
      ['就诊提示', '请留意就诊卡上的报到时间与地点。改约、退号后以最新状态为准。'],
    ],
  }
}
export function feesPaper(d: Detail): Paper {
  const rows: PaperRow[] = [
    ['就诊人', d.visit.realName],
    ['累计实收', money(d.receipts.reduce((n, r) => n + r.amount, 0))],
  ]
  for (const r of d.receipts) {
    const name =
      r.itemName || (r.orderId ? d.orders.find((i) => i.id === r.orderId)?.itemName : '挂号费') || '门诊项目'
    rows.push([
      r.method + '  #' + r.id,
      [
        name + '    ' + money(r.amount) + '    ' + channels[r.payChannel],
        r.createdAt.replace('T', ' ').slice(0, 19),
        '经办  ' + r.actor,
        r.sourceActor ? '原收款人  ' + r.sourceActor : '',
        r.tradeNo ? '商户单号  ' + r.tradeNo : '',
        r.bundleNo ? '合并付款单  ' + r.bundleNo : '',
        r.gatewayNo ? '渠道流水  ' + r.gatewayNo : '',
        r.originalNo ? '原收款单  ' + r.originalNo : '',
      ]
        .filter(Boolean)
        .join('\n'),
    ])
  }
  return {
    title: '门诊费用明细',
    subtitle: vid(d.visit.id) + '    /    就诊日  ' + d.visit.visitDay + '    /    模拟收退款流水',
    rows,
  }
}

// 患者本次就诊并行任务清单（纯逻辑、零 DOM/Pinia 依赖）。
// 严格按 visit.id 过滤当前就诊，地点仅通过 destinations.ts 解析，未知时不猜测。

import { rxDecision, rxLabels } from '../rx/stages'
import { destination, destinationHint } from '../../destinations'
import { displayDate, hasPublishedReport, techComplete } from '../../clinical'
import type { Doctor, Item, Kind, ServiceItem, Visit } from '../../types'

export type TaskGroup = 'action' | 'waiting' | 'done'

export type TaskTag =
  | 'UNPAID'
  | 'RX_READY'
  | 'RX_PROCESSING'
  | 'RX_RESOLVED'
  | 'RX_REJECTED'
  | 'GO_CHECK'
  | 'SCHEDULED' | 'CHECKED_IN' | 'EXAM_CALLED' | 'RECOLLECT' | 'RECEIVED'
  | 'BARCODED'
  | 'REVIEW'
  | 'REWORK'
  | 'COLLECTED'
  | 'SIGNED_IN'
  | 'RECORDED'
  | 'REPORT_DONE'
  | 'REPORT_PENDING'
  | 'RX_DONE'
  | 'RETURNED'
  | 'REFUNDED'
  | 'VOID'
  | 'RETURN_DOCTOR'

export interface JourneyTask {
  id: string
  itemId?: number
  visitId: number
  kind?: Kind
  group: TaskGroup
  tag: TaskTag
  badge: string
  title: string
  detail: string
  amountFen?: number
  location: string
  locationKnown: boolean
  guideTo?: string
  guideClinic?: number
  primaryAction?: 'pay' | 'guide' | 'view'
  actionLabel?: string
  detailTab: 'orders' | 'fees'
  meta?: string
  item?: Item
}

export interface PatientJourneySummary {
  visitId: number
  headline: string
  subtitle: string
  tone: 'action' | 'waiting' | 'return' | 'done' | 'empty'
  unpaidCount: number
  unpaidTotalFen: number
  unpaidItems: Item[]
  totalTechCount: number
  doneTechCount: number
  pendingTechCount: number
  partialReports: boolean
  readyToReturn: boolean
  action: JourneyTask[]
  waiting: JourneyTask[]
  done: JourneyTask[]
}

const KIND_LABELS: Record<Kind, string> = {
  CHECK: '检查',
  LAB: '检验',
  TREAT: '处置',
  RX: '处方',
}

function resolvePlace(item: Item, services: readonly ServiceItem[]) {
  const catalog = services
  const addr = destination(item, catalog)
  if (!addr) {
    return {
      location: '请向导诊台确认地点',
      locationKnown: false,
      guideTo: undefined,
    }
  }
  return {
    location: destinationHint(item, catalog),
    locationKnown: true,
    guideTo: addr,
  }
}

function isRejectedRx(item: Item): boolean {
  return item.kind === 'RX' && item.document?.decision === 'REJECTED' &&
    item.rxStage !== 'CLOSED' && item.rxStage !== 'REPLACED'
}

function isReturnedRx(item: Item): boolean {
  return item.orderState === 'RETURNED' || (item.kind === 'RX' && item.document?.decision === 'RETURNED')
}

function formatMeta(item: Item): string | undefined {
  const parts: string[] = []
  const p = item.progress
  if (!p) return undefined
  if (p.appointmentAt) parts.push('预约 ' + displayDate(p.appointmentAt))
  if (p.barcode) {
    parts.push([p.sampleType || '标本', '条码 ' + p.barcode].filter(Boolean).join(' · '))
  }
  return parts.length ? parts.join('　') : undefined
}

function classifyItem(visitId: number, item: Item, services: readonly ServiceItem[]): JourneyTask {
  const kindText = KIND_LABELS[item.kind]
  const amountFen = item.unitPrice * item.quantity
  const place = resolvePlace(item, services)
  const meta = formatMeta(item)
  const base = {
    id: `item-${visitId}-${item.id}`,
    itemId: item.id,
    visitId,
    kind: item.kind,
    title: item.itemName,
    location: place.location,
    locationKnown: place.locationKnown,
    meta,
    item,
  }

  // 1) 未缴费 -> 现在可以办
  if (item.orderState === 'UNPAID') {
    return {
      ...base,
      group: 'action',
      tag: 'UNPAID',
      badge: `${kindText} · 未缴费`,
      detail: '请先核对项目和金额，缴费后再前往办理。',
      location: '',
      amountFen,
      primaryAction: 'pay',
      actionLabel: '去缴费',
      detailTab: 'orders',
    }
  }

  // 2) 审方驳回 -> 现在可以办（查看原因并回原诊室核对，无需重复挂号）
  if (isRejectedRx(item)) {
    return {
      ...base,
      group: 'action',
      tag: 'RX_REJECTED',
      badge: '审方驳回',
      detail: '药房已退回处方并退款，请查看原因并回原诊室核对，无需重复挂号。',
      location: '已退回并退款，请回原诊室核对',
      locationKnown: false,
      guideTo: undefined,
      primaryAction: 'view',
      actionLabel: '查看原因',
      detailTab: 'orders',
    }
  }

  if (item.kind === 'RX' && (item.rxStage === 'CLOSED' || item.rxStage === 'REPLACED')) {
    return {
      ...base, group: 'done', tag: 'RX_RESOLVED', badge: rxLabels[item.rxStage] + ' · 已退费',
      detail: rxDecision(item), location: '', locationKnown: false, guideTo: undefined,
      primaryAction: 'view', actionLabel: '查看处理结果', detailTab: 'orders',
    }
  }

  // 3) 退药 -> 已完成（保留查看原因入口）
  if (isReturnedRx(item)) {
    return {
      ...base,
      group: 'done',
      tag: 'RETURNED',
      badge: '已退药',
      detail: '处方已退药并生成原单退款，可查看退药原因。',
      location: '无需取药，已退药退款',
      locationKnown: false,
      guideTo: undefined,
      primaryAction: 'view',
      actionLabel: '查看原因',
      detailTab: 'orders',
    }
  }

  // 4) 已作废 / 已退费 -> 已完成
  if (item.orderState === 'VOID') {
    return {
      ...base,
      group: 'done',
      tag: 'VOID',
      badge: `${kindText} · 已作废`,
      detail: '该医嘱已作废，不计入需要等待的报告。',
      location: '无需前往',
      locationKnown: false,
      guideTo: undefined,
      primaryAction: 'view',
      actionLabel: '查看详情',
      detailTab: 'orders',
    }
  }

  if (item.orderState === 'REFUNDED') {
    return {
      ...base,
      group: 'done',
      tag: 'REFUNDED',
      badge: `${kindText} · 已退费`,
      detail: '项目已退费取消，无需继续办理。',
      location: '无需前往',
      locationKnown: false,
      guideTo: undefined,
      primaryAction: 'view',
      actionLabel: '查看费用',
      detailTab: 'fees',
    }
  }

  // 5) 已完成（报告已出 / 已取药） -> 已完成
  if (item.orderState === 'DONE') {
    if (item.kind === 'RX') {
      return {
        ...base,
        group: 'done',
        tag: 'RX_DONE',
        badge: '已取药',
        detail: '药品已发放，可在详情中核对用药说明。',
        location: '已完成取药',
        locationKnown: false,
        guideTo: undefined,
        primaryAction: 'view',
        actionLabel: '查看处方',
        detailTab: 'orders',
      }
    }
    if (!techComplete(item)) {
      return {
        ...base,
        group: 'waiting',
        tag: 'REPORT_PENDING',
        badge: '报告暂未发布',
        detail: '报告状态正在核对，请等待发布，无需重复缴费。',
        location: '',
        primaryAction: 'view',
        actionLabel: '查看进度',
        detailTab: 'orders',
      }
    }
    const published = hasPublishedReport(item)
    const label =
      item.kind === 'CHECK' ? '检查报告已出' : item.kind === 'LAB' ? '检验报告已出' : '处置已完成'
    return {
      ...base,
      group: 'done',
      tag: 'REPORT_DONE',
      badge: label,
      detail: published ? '报告已发布，可在线查看。' : '项目已完成，可点击查看详情。',
      location: '',
      locationKnown: false,
      guideTo: undefined,
      primaryAction: 'view',
      actionLabel: published ? '查看报告' : '查看详情',
      detailTab: 'orders',
    }
  }

  // 6) 已缴费待办理 / 进行中（orderState === 'PAID'）
  if (item.kind === 'RX') {
    if (item.rxStage !== 'READY') {
      const stage = item.rxStage || 'REVIEW'
      return {
        ...base, group: 'waiting', tag: 'RX_PROCESSING', badge: rxLabels[stage],
        detail: '药费已付，待药房复核通过后会提示取药，请勿重复缴费。',
        location: '', locationKnown: false, guideTo: undefined,
        primaryAction: 'view', actionLabel: '查看处方', detailTab: 'orders',
      }
    }
    return {
      ...base,
      group: 'action',
      tag: 'RX_READY',
      badge: '处方待取',
      detail: '请携带就诊凭证，核对药品和数量。',
      guideTo: place.guideTo,
      primaryAction: place.locationKnown ? 'guide' : 'view',
      actionLabel: place.locationKnown ? '查看位置' : '查看详情',
      detailTab: 'orders',
    }
  }

  const stage = item.progress?.stage
  if (stage === 'REVIEW') {
    return {
      ...base,
      group: 'waiting',
      tag: 'REVIEW',
      badge: '检查待审核',
      detail: '检查报告已提交，正在双人复核，审核通过后可查看。',
      primaryAction: 'view',
      actionLabel: '查看进度',
      detailTab: 'orders',
    }
  }

  if (stage === 'REWORK') {
    return {
      ...base,
      group: 'waiting',
      tag: 'REWORK',
      badge: '复核退回',
      detail: '检查报告复核退回修改中，将由检查科室重新审核，无需重新缴费。',
      primaryAction: 'view',
      actionLabel: '查看进度',
      detailTab: 'orders',
    }
  }

  if(stage==='EXAM_CALLED' || stage==='CHECKED_IN' || stage==='RECOLLECT' || stage==='RECEIVED') {
    const copy={
      EXAM_CALLED:['检查已叫号','请前往'+(item.progress?.roomName||'现场通知的检查室')+'，出示就诊凭证。'],
      CHECKED_IN:['检查已签到','已完成检查签到，请在候检区留意叫号。'],
      RECOLLECT:['需要重新采集','请携带就诊凭证去检验区核对新条码，无需重复缴费。'],
      RECEIVED:['标本已签收','检验科已签收标本，请等待报告。']
    } as const
    const [badge,detail]=copy[stage]
    return {...base,tag:stage,group:stage==='EXAM_CALLED'||stage==='RECOLLECT'?'action':'waiting',
      badge,detail,primaryAction:'view',actionLabel:'查看进度',detailTab:'orders'}
  }
  if (stage === 'COLLECTED') {
    return {
      ...base,
      group: 'waiting',
      tag: 'COLLECTED',
      badge: '标本已采',
      detail: '标本已完成采集，正在检验出报告，请留意更新。',
      primaryAction: 'view',
      actionLabel: '查看进度',
      detailTab: 'orders',
    }
  }

  if (stage === 'SIGNED_IN') {
    return {
      ...base,
      group: 'waiting',
      tag: 'SIGNED_IN',
      badge: '处置签到',
      detail: '已完成处置签到，请配合现场处理并等待结果确认。',
      primaryAction: 'view',
      actionLabel: '查看进度',
      detailTab: 'orders',
    }
  }

  if (stage === 'RECORDED') {
    return {
      ...base,
      group: 'waiting',
      tag: 'RECORDED',
      badge: '处置待确认',
      detail: '处置记录已填写，正在等待确认完成。',
      primaryAction: 'view',
      actionLabel: '查看进度',
      detailTab: 'orders',
    }
  }

  if (stage === 'SCHEDULED') {
    return {
      ...base,
      group: 'action',
      tag: 'SCHEDULED',
      badge: '检查已预约',
      detail: displayDate(item.progress?.appointmentAt)+' · '+(item.progress?.roomName||'请按预约时间前往对应检查区登记。'),
      guideTo: place.guideTo,
      primaryAction:'view',
      actionLabel:'预约详情',
      detailTab: 'orders',
    }
  }

  if (stage === 'BARCODED') {
    return {
      ...base,
      group: 'action',
      tag: 'BARCODED',
      badge: '待采样',
      detail: '标本条码已生成，请前往检验区配合采样。',
      guideTo: place.guideTo,
      primaryAction: place.locationKnown ? 'guide' : 'view',
      actionLabel: place.locationKnown ? '查看位置' : '查看详情',
      detailTab: 'orders',
    }
  }

  if(item.kind==='CHECK' && item.orderState==='PAID' && !stage) return {
    ...base,group:'action',tag:'GO_CHECK',badge:'检查 · 待办理',
    detail:'已缴费，可在线选择检查地点和时间，也可到检查区办理。',
    guideTo:place.guideTo,primaryAction:'view',actionLabel:'预约检查',detailTab:'orders',
  }
  return {
    ...base,
    group: 'action',
    tag: 'GO_CHECK',
    badge: `${kindText} · 待办理`,
    detail: place.locationKnown
      ? `已缴费，请${place.location}办理。`
      : '已缴费，地点暂未录入，请向导诊台确认地点。',
    guideTo: place.guideTo,
    primaryAction: place.locationKnown ? 'guide' : 'view',
    actionLabel: place.locationKnown ? '查看位置' : '查看详情',
    detailTab: 'orders',
  }
}

/**
 * 构建当前就诊的并行任务清单。
 * 严格过滤 item.registerId === visit.id，避免多就诊或切换家人时串单。
 */
export function buildPatientTasks(
  visit: Visit,
  items: readonly Item[],
  doctor?: Doctor,
  services: readonly ServiceItem[] = [],
): PatientJourneySummary {
  const scoped = items.filter((item) => item.registerId === visit.id)
  const action: JourneyTask[] = []
  const waiting: JourneyTask[] = []
  const done: JourneyTask[] = []
  const unpaidItems: Item[] = []

  for (const item of scoped) {
    if (item.orderState === 'UNPAID') unpaidItems.push(item)
    const task = classifyItem(visit.id, item, services)
    if (task.group === 'action') action.push(task)
    else if (task.group === 'waiting') waiting.push(task)
    else done.push(task)
  }

  const activeTech = scoped.filter(
    (item) => item.kind !== 'RX' && !['VOID', 'REFUNDED', 'RETURNED'].includes(item.orderState),
  )
  const doneTech = activeTech.filter(techComplete)
  const hasReports = doneTech.some(hasPublishedReport)
  const pendingTechCount = activeTech.length - doneTech.length
  const partialReports = hasReports && pendingTechCount > 0

  // A prescription, even when returned, belongs to the phase after diagnosis.
  const hasPrescription = scoped.some((item) => item.kind === 'RX')
  const hasRejectedRx = scoped.some(isRejectedRx)
  const visitOngoing = visit.visitState === 'IN_VISIT'

  // 只有必要医技报告全部出齐、无待处理或已开处方、无驳回待核对时才提示回原诊室
  const readyToReturn =
    visitOngoing && visit.canReturn!==false && !visit.returnLine && activeTech.length > 0 && pendingTechCount === 0 && !hasPrescription

  if (readyToReturn) {
    const roomKnown = doctor?.id === visit.doctorId && !!doctor.room?.trim()
    action.unshift({
      id: `return-${visit.id}`,
      visitId: visit.id,
      group: 'action',
      tag: 'RETURN_DOCTOR',
      badge: '可以回诊',
      title: hasReports ? '全部报告已出齐，请回原诊室' : '处置已完成，请回原诊室',
      detail: '医生可直接查看本次结果，无需重复挂号。',
      location: roomKnown ? `前往 ${doctor!.room}` : '请向导诊台确认原诊室位置',
      locationKnown: roomKnown,
      guideClinic: roomKnown ? doctor!.id : undefined,
      primaryAction: roomKnown ? 'guide' : 'view',
      actionLabel: roomKnown ? '查看诊室' : '查看详情',
      detailTab: 'orders',
    })
  }

  const unpaidTotalFen = unpaidItems.reduce((sum, item) => sum + item.unitPrice * item.quantity, 0)

  let headline = '当前暂无待办项目'
  let subtitle = '医生开立检查、检验、处置或处方后，这里会列出下一步去哪里。'
  let tone: PatientJourneySummary['tone'] = 'empty'

  if (readyToReturn) {
    headline = '本次医技项目已完成'
    subtitle = '请带好就诊凭证，按下方指引回诊。'
    tone = 'return'
  } else if (visit.returnLine && visitOngoing && !hasPrescription && pendingTechCount===0) {
    headline = visit.returnLine.state==='SEEN' ? '医生已继续接诊' : '回诊报到成功'
    subtitle = '已完成的报告可在下方查看，无需重复挂号。'
  } else if (hasRejectedRx) {
    headline = '处方被药房驳回，请先查看原因'
    subtitle = partialReports
      ? `已自动退款，请回原诊室核对（无需重复挂号）；另有部分报告已出（${doneTech.length} / ${activeTech.length} 项）。`
      : '已自动退款，请回原诊室核对，无需重复挂号。'
    tone = 'action'
  } else if (unpaidItems.length > 0) {
    headline = unpaidItems.length === 1 && unpaidItems[0]?.kind === 'RX'
      ? '处方已开，请先缴费再取药'
      : '有 ' + unpaidItems.length + ' 项待缴费'
    subtitle = '请核对项目与金额，缴费后这里会显示办理地点。'
  } else if (partialReports) {
    headline = `部分报告已出（${doneTech.length} / ${activeTech.length} 项）`
    subtitle = `还有 ${pendingTechCount} 项未完成，请待其余报告出齐后再一起回原诊室。`
    tone = waiting.length > 0 && action.length === 0 ? 'waiting' : 'action'
  } else if (action.length > 0 && action.every(t => t.tag === 'RX_READY')) {
    headline = '药费已付，请前往药房取药'
    subtitle = waiting.some(t => t.tag === 'RX_PROCESSING')
      ? '仅领取标明待取的药品，其他处方仍在处理中。'
      : '请携带就诊凭证，取药后核对药品与数量。'
  } else if (action.length > 0) {
    headline = `现在有 ${action.length} 项可以办理`
    subtitle = waiting.length > 0 ? `另有 ${waiting.length} 项正在等结果。` : '完成后可随时在这里查看进度。'
    tone = 'action'
  } else if (waiting.length && waiting.every(t => t.tag === 'RX_PROCESSING')) {
    headline = '药费已付，等待药房处理'
    subtitle = '复核通过后会提示取药，无需重复缴费。'
    tone = 'waiting'
  } else if (waiting.length > 0) {
    headline = `正在等待 ${waiting.length} 项结果`
    subtitle = '结果更新后将自动提示，无需反复询问窗口。'
    tone = 'waiting'
  } else if (done.length > 0) {
    headline = scoped.every((item) => item.orderState === 'DONE') ? '本次项目已全部完成' : '当前没有待办项目'
    subtitle = '下方可查看项目记录与费用。'
    tone = 'done'
  }

  return {
    visitId: visit.id,
    headline,
    subtitle,
    tone,
    unpaidCount: unpaidItems.length,
    unpaidTotalFen,
    unpaidItems,
    totalTechCount: activeTech.length,
    doneTechCount: doneTech.length,
    pendingTechCount,
    partialReports,
    readyToReturn,
    action,
    waiting,
    done,
  }
}

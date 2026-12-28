// 患者移动端报告中心（纯只读逻辑、复用 journey/tasks.ts 业务判断）。
// 严格按 当前就诊卡 (patientId) -> 就诊号 (registerId) -> 项目号 (item.id) 三层关联。
// 绝不按姓名、项目名或日期猜测；绝不把未发布阶段、无报告处置或退款列作可读报告；不自动生成临床解读。

import { buildPatientTasks, type JourneyTask } from '../journey/tasks'
import { hasPublishedReport } from '../../clinical'
import type { Doctor, Item, Kind, ServiceItem, Visit } from '../../types'

export type ReportBucket = 'published' | 'waiting' | 'action' | 'other'
export type ReportFilter = 'all' | 'published' | 'waiting' | 'action'
export type ReturnStatus = 'READY' | 'PARTIAL' | 'NONE'

export interface ReportCenterInput {
  activePatientId: number | null | undefined
  visits: readonly Visit[]
  orders: readonly Item[]
  doctors: readonly Doctor[]
  pastDoctors?: readonly Doctor[]
  services: readonly ServiceItem[]
  offline?: boolean
  syncing?: boolean
  busy?: boolean
}

export interface ReportEntry {
  key: string
  visitId: number
  itemId: number
  kind: Kind
  kindText: string
  bucket: ReportBucket
  badge: string
  title: string
  duplicateName: boolean
  disambiguator: string
  updatedText: string
  detailText: string
  objectiveMeta: string
  amountFen?: number
  location: string
  locationKnown: boolean
  guideTo?: string
  primaryLabel: string
  primaryAction: 'view' | 'pay' | 'guide'
  detailTab: 'orders' | 'fees'
  canPay: boolean
  ariaLabel: string
}

export interface ReportVisitGroup {
  visitId: number
  patientId: number
  visitDay: string
  visitState: Visit['visitState']
  visitStateText: string
  isOngoing: boolean
  department: string
  doctorName: string
  room: string
  roomKnown: boolean
  doctorId: number
  returnStatus: ReturnStatus
  returnText: string
  returnSubtext: string
  totalTechCount: number
  doneTechCount: number
  pendingTechCount: number
  publishedCount: number
  waitingCount: number
  actionCount: number
  otherCount: number
  entries: ReportEntry[]
  published: ReportEntry[]
  waiting: ReportEntry[]
  action: ReportEntry[]
  other: ReportEntry[]
}

export interface ReportCenterModel {
  stale: boolean
  staleNotice: string
  totalPublished: number
  totalWaiting: number
  totalAction: number
  totalOther: number
  groups: ReportVisitGroup[]
}

const KIND_LABELS: Record<Kind, string> = {
  CHECK: '检查',
  LAB: '检验',
  TREAT: '处置',
  RX: '处方',
}

const VISIT_STATE_LABELS: Record<Visit['visitState'], string> = {
  BOOKED: '待报到',
  NO_SHOW: '未报到',
  EXPIRED: '已过期',
  WAITING: '候诊中',
  CALLED: '已叫号',
  IN_VISIT: '接诊中',
  FINISHED: '已结诊',
  CANCELLED: '已退号',
}

function formatDateTime(iso?: string | null): string {
  if (!iso) return ''
  return iso.replace('T', ' ').slice(5, 16)
}

function buildObjectiveMeta(item: Item, bucket: ReportBucket): string {
  const parts: string[] = []
  if (bucket === 'published') {
    const readingCount = item.document?.readings?.length ?? 0
    if (readingCount > 0) {
      parts.push(`含 ${readingCount} 项指标（请由门诊医生结合病情解读）`)
    }
    if (item.progress?.reviewer || item.document?.reviewedBy) {
      parts.push(item.kind === 'TREAT' ? '已确认处置完成' : '已完成复核')
    }
  } else if (bucket === 'waiting') {
    if (item.progress?.barcode) {
      parts.push([item.progress.sampleType || '标本', '条码 ' + item.progress.barcode].filter(Boolean).join(' · '))
    }
  } else if (bucket === 'action') {
    if (item.progress?.appointmentAt) {
      parts.push('预约 ' + formatDateTime(item.progress.appointmentAt))
    } else if (item.progress?.barcode) {
      parts.push([item.progress.sampleType || '标本', '条码 ' + item.progress.barcode].filter(Boolean).join(' · '))
    }
  }
  return parts.join(' · ')
}

function resolveBucket(item: Item, task: JourneyTask): ReportBucket {
  if (hasPublishedReport(item)) return 'published'
  if (item.orderState === 'DONE') return 'other'
  if (task.group === 'waiting') return 'waiting'
  if (task.group === 'action') return 'action'
  return 'other'
}

export function buildReportCenter(input: ReportCenterInput): ReportCenterModel {
  const stale = !!input.offline || !!input.syncing
  const staleNotice = input.offline
    ? '当前网络已断开，显示可能不是最新报告状态，恢复联网后自动更新。'
    : input.syncing
      ? '正在重新同步最新报告状态，请稍候。'
      : ''

  if (input.activePatientId == null) {
    return {
      stale,
      staleNotice,
      totalPublished: 0,
      totalWaiting: 0,
      totalAction: 0,
      totalOther: 0,
      groups: [],
    }
  }

  const doctorMap = new Map<number, Doctor>()
  for (const d of input.pastDoctors ?? []) doctorMap.set(d.id, d)
  for (const d of input.doctors) doctorMap.set(d.id, d)

  // 第一层：严格按当前就诊卡 patientId 过滤就诊记录
  const ownedVisits = input.visits
    .filter((v) => v.patientId === input.activePatientId)
    .slice()
    .sort((a, b) => {
      const aLive = a.visitState === 'IN_VISIT' ? 0 : 1
      const bLive = b.visitState === 'IN_VISIT' ? 0 : 1
      if (aLive !== bLive) return aLive - bLive
      const dayCmp = (b.visitDay || '').localeCompare(a.visitDay || '')
      return dayCmp !== 0 ? dayCmp : b.id - a.id
    })

  // 第二层：预先按 registerId 归组医嘱，绝不跨就诊混入
  const ordersByVisit = new Map<number, Item[]>()
  for (const o of input.orders) {
    const list = ordersByVisit.get(o.registerId)
    if (list) list.push(o)
    else ordersByVisit.set(o.registerId, [o])
  }

  const groups: ReportVisitGroup[] = []
  let totalPublished = 0
  let totalWaiting = 0
  let totalAction = 0
  let totalOther = 0

  for (const visit of ownedVisits) {
    const visitOrders = ordersByVisit.get(visit.id) ?? []
    const techOrders = visitOrders.filter((o) => o.kind !== 'RX')
    if (techOrders.length === 0) continue

    const doc = doctorMap.get(visit.doctorId)
    const isOngoing = visit.visitState === 'IN_VISIT'
    const journey = buildPatientTasks(visit, visitOrders, doc, input.services)
    const taskByItemId = new Map<number, JourneyTask>()
    for (const t of [...journey.action, ...journey.waiting, ...journey.done]) {
      if (t.itemId != null && t.visitId === visit.id) {
        taskByItemId.set(t.itemId, t)
      }
    }

    // 检测当前就诊内是否存在同名医技项目
    const nameCounts = new Map<string, number>()
    for (const o of techOrders) {
      const key = (o.itemName || '').trim()
      nameCounts.set(key, (nameCounts.get(key) ?? 0) + 1)
    }

    const published: ReportEntry[] = []
    const waiting: ReportEntry[] = []
    const action: ReportEntry[] = []
    const other: ReportEntry[] = []

    const sortedTech = techOrders.slice().sort((a, b) => {
      const tCmp = (b.updatedAt || b.createdAt || '').localeCompare(a.updatedAt || a.createdAt || '')
      return tCmp !== 0 ? tCmp : b.id - a.id
    })

    for (const item of sortedTech) {
      const task = taskByItemId.get(item.id)
      if (!task) continue
      const bucket = resolveBucket(item, task)
      const duplicateName = (nameCounts.get((item.itemName || '').trim()) ?? 0) > 1
      const updatedText = formatDateTime(item.updatedAt || item.createdAt)
      const disambiguatorParts: string[] = []
      if (duplicateName) {
        disambiguatorParts.push('项目 #' + item.id)
        if (updatedText) disambiguatorParts.push(updatedText)
        if (item.progress?.barcode) disambiguatorParts.push('条码 ' + item.progress.barcode)
      }
      const disambiguator = disambiguatorParts.join(' · ')

      const kindText = KIND_LABELS[item.kind]
      const title = item.itemName?.trim() || `${kindText}项目`

      let badge = task.badge
      let detailText = task.detail
      let primaryLabel = '查看详情'
      let primaryAction: ReportEntry['primaryAction'] = 'view'
      let detailTab: 'orders' | 'fees' = task.detailTab
      let canPay = false

      if (bucket === 'published') {
        badge = `${kindText}报告已发布`
        detailText = '报告已由科室发布，点击查看完整内容与打印。'
        primaryLabel = '查看报告'
        primaryAction = 'view'
        detailTab = 'orders'
      } else if (bucket === 'waiting') {
        // 严禁泄露任何未发布草稿文本；只展示安全的流程状态说明。
        detailText =
          item.progress?.stage === 'REWORK'
            ? '报告复核退回修改中，暂不可查看内容，无需重新缴费。'
            : item.progress?.stage === 'REVIEW'
              ? '报告正在双人复核中，审核通过后才可查看。'
              : task.detail
        primaryLabel = '查看进度'
        primaryAction = 'view'
        detailTab = 'orders'
      } else if (bucket === 'action') {
        if (item.orderState === 'UNPAID') {
          canPay = isOngoing && !stale && !input.busy
          primaryLabel = canPay ? '去缴费' : '查看详情'
          primaryAction = canPay ? 'pay' : 'view'
          detailText = isOngoing
            ? '尚未缴费，完成缴费后方可办理并出报告。'
            : '当前就诊已结束或暂未开诊，如需核对请联系窗口。'
        } else {
          primaryLabel = task.locationKnown && task.guideTo ? '查看位置' : '查看详情'
          primaryAction = task.locationKnown && task.guideTo ? 'guide' : 'view'
        }
      } else {
        if (task.tag === 'REPORT_PENDING') {
          primaryLabel = '查看进度'
        } else if (item.orderState === 'DONE' && !item.report?.trim()) {
          badge = `${kindText}已完成（无文本报告）`
          detailText = '该项目无独立文本报告，可点击查看执行记录。'
          primaryLabel = '查看记录'
        } else if (item.orderState === 'REFUNDED') {
          badge = `${kindText} · 已退费`
          detailText = '项目已退费取消，不会生成报告。'
          primaryLabel = '查看费用'
          detailTab = 'fees'
        } else {
          primaryLabel = '查看详情'
        }
      }

      const ariaLabel = [
        primaryLabel,
        title,
        duplicateName ? `项目 ${item.id}` : '',
        badge,
      ]
        .filter(Boolean)
        .join(' · ')

      const entry: ReportEntry = {
        key: `${visit.id}-${item.id}`,
        visitId: visit.id,
        itemId: item.id,
        kind: item.kind,
        kindText,
        bucket,
        badge,
        title,
        duplicateName,
        disambiguator,
        updatedText,
        detailText,
        objectiveMeta: buildObjectiveMeta(item, bucket),
        amountFen: item.orderState === 'UNPAID' ? item.unitPrice * item.quantity : undefined,
        location: task.location,
        locationKnown: task.locationKnown,
        guideTo: task.guideTo,
        primaryLabel,
        primaryAction,
        detailTab,
        canPay,
        ariaLabel,
      }

      if (bucket === 'published') published.push(entry)
      else if (bucket === 'waiting') waiting.push(entry)
      else if (bucket === 'action') action.push(entry)
      else other.push(entry)
    }

    const entries = [...action, ...waiting, ...published, ...other]
    if (entries.length === 0) continue

    // 已结诊/取消/过期历史就诊绝不提示重新回诊
    let returnStatus: ReturnStatus = 'NONE'
    let returnText = ''
    let returnSubtext = ''
    const room = doc?.id === visit.doctorId ? doc.room?.trim() || '' : ''
    if (!stale && isOngoing && journey.readyToReturn) {
      returnStatus = 'READY'
      returnText = published.length ? '全部报告已出齐，可回原诊室复看（无需重复挂号）' : '处置已完成，可回原诊室复看（无需重复挂号）'
      returnSubtext = room ? `请携带就诊凭证前往 ${room}` : '诊室位置待确认，请向导诊台核对'
    } else if (!stale && isOngoing && journey.partialReports) {
      returnStatus = 'PARTIAL'
      returnText = `部分报告已出（${journey.doneTechCount} / ${journey.totalTechCount} 项），暂无需回诊室`
      returnSubtext = `还有 ${journey.pendingTechCount} 项等待或待办，出齐后再一起回诊。`
    }

    totalPublished += published.length
    totalWaiting += waiting.length
    totalAction += action.length
    totalOther += other.length

    groups.push({
      visitId: visit.id,
      patientId: visit.patientId,
      visitDay: visit.visitDay,
      visitState: visit.visitState,
      visitStateText: VISIT_STATE_LABELS[visit.visitState] ?? '状态待确认',
      isOngoing,
      department: doc?.department?.trim() || '门诊信息待确认',
      doctorName: doc?.name?.trim() || '',
      room,
      roomKnown: !!room,
      doctorId: visit.doctorId,
      returnStatus,
      returnText,
      returnSubtext,
      totalTechCount: journey.totalTechCount,
      doneTechCount: journey.doneTechCount,
      pendingTechCount: journey.pendingTechCount,
      publishedCount: published.length,
      waitingCount: waiting.length,
      actionCount: action.length,
      otherCount: other.length,
      entries,
      published,
      waiting,
      action,
      other,
    })
  }

  return {
    stale,
    staleNotice,
    totalPublished,
    totalWaiting,
    totalAction,
    totalOther,
    groups,
  }
}

export function filterGroupEntries(group: ReportVisitGroup, filter: ReportFilter): ReportEntry[] {
  if (filter === 'published') return group.published
  if (filter === 'waiting') return group.waiting
  if (filter === 'action') return group.action
  return group.entries
}

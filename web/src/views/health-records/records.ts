// 手机健康档案（纯只读逻辑，零 DOM / 网络 / 本地存储 / 第三方依赖）。
// 严格按 当前就诊卡 (patientId) -> 就诊号 (visit.id) -> 项目号 (order.registerId / order.id) 三层关联。
// 绝不按姓名归属；绝不展示未发布草稿；绝不为做图虚构数值；不输出任何诊疗结论或用药建议。

import { hasPublishedReport, techComplete } from '../../clinical'
import { rxQueue, rxLabels } from '../rx/stages'
import type { Doctor, Item, Kind, Reading, Visit } from '../../types'

export type RecordKindFilter = 'all' | 'reports' | 'rx' | 'exception'

export interface HealthRecordsInput {
  patientId: number | null | undefined
  visits: readonly Visit[]
  orders: readonly Item[]
  doctors: readonly Doctor[]
  offline?: boolean
}

export interface HealthRecordsFilter {
  date: string // 'all' | 'YYYY-MM-DD' | 'missing' | 'range'
  from?: string
  to?: string
  department: string // 'all' | department label
  kind: RecordKindFilter
}

export interface ViewTarget {
  visitId: number
  itemId?: number
  tab?: 'orders' | 'fees'
}

export interface TimelineItemSummary {
  id: number
  visitId: number
  kind: Kind
  kindLabel: string
  title: string
  badge: string
  tone: 'published' | 'active' | 'pending' | 'exception' | 'neutral'
  duplicateName: boolean
  disambiguator: string
  updatedText: string
  objectiveMeta: string
  target: ViewTarget
}

export interface TimelineVisitEntry {
  id: number
  patientId: number
  visitDay: string
  dateKey: string // 'YYYY-MM-DD' | 'missing'
  dateLabel: string
  dateMissing: boolean
  timeText: string
  department: string
  departmentMissing: boolean
  doctorName: string
  doctorMissing: boolean
  room: string
  visitState: Visit['visitState']
  visitStateLabel: string
  visitTone: 'active' | 'done' | 'cancelled' | 'neutral'
  isCancelledOrException: boolean
  publishedReports: TimelineItemSummary[]
  prescriptions: TimelineItemSummary[]
  exceptionItems: TimelineItemSummary[]
  pendingTechCount: number
  pendingTechHint: string
  hasPublishedReport: boolean
  hasPrescription: boolean
  hasException: boolean
  missingNotes: string[]
}

export interface LabComparisonPoint {
  orderId: number
  visitId: number
  date: string
  timeText: string
  disambiguator: string
  rawValue: string
  numericValue: number
  unit: string
  rangeText: string
  flag?: Reading['flag']
  flagText: string
  barStart: number
  barPercent: number
  target: ViewTarget
}

export interface LabComparisonSeries {
  key: string
  itemId: number
  itemName: string
  metricName: string
  unit: string
  zeroPercent: number
  minValue: number
  maxValue: number
  points: LabComparisonPoint[]
}

export interface LabUncomparableHint {
  key: string
  itemId: number
  itemName: string
  metricName: string
  reason: string
}

export interface HealthRecordsModel {
  hasCard: boolean
  patientId: number | null
  patientName: string
  patientNameMissing: boolean
  offline: boolean
  timeline: TimelineVisitEntry[]
  dateOptions: { value: string; label: string }[]
  departmentOptions: string[]
  totalPublishedReports: number
  totalPrescriptions: number
  totalExceptions: number
  hasPublishedLab: boolean
  comparisons: LabComparisonSeries[]
  uncomparableHints: LabUncomparableHint[]
}

export const COMPARISON_DISCLAIMER =
  '仅客观对照同项目、同指标、同单位的已发布检验数值、单位与日期，不提供诊疗结论或用药建议，请由门诊医生结合病情判读。'

const MISSING_DEPT_LABEL = '科室信息待确认'
const MISSING_DOCTOR_LABEL = '医生信息待确认'
const MISSING_DATE_LABEL = '就诊日期缺失'
const MISSING_PATIENT_LABEL = '就诊人信息待补全'

const KIND_LABELS: Record<Kind, string> = {
  CHECK: '检查',
  LAB: '检验',
  TREAT: '处置',
  RX: '处方',
}

const VISIT_STATE_META: Record<
  Visit['visitState'],
  { label: string; tone: TimelineVisitEntry['visitTone']; exception: boolean }
> = {
  BOOKED: { label: '待报到', tone: 'neutral', exception: false },
  WAITING: { label: '候诊中', tone: 'active', exception: false },
  CALLED: { label: '已叫号', tone: 'active', exception: false },
  IN_VISIT: { label: '接诊中', tone: 'active', exception: false },
  FINISHED: { label: '已结诊', tone: 'done', exception: false },
  CANCELLED: { label: '已退号 · 已撤销', tone: 'cancelled', exception: true },
  NO_SHOW: { label: '未报到', tone: 'cancelled', exception: true },
  EXPIRED: { label: '已过期', tone: 'cancelled', exception: true },
}

const NUMERIC_VALUE_RE = /^[+-]?\d+(?:\.\d+)?$/
const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d+)?)?(?:Z|[+-]\d{2}:\d{2})?)?$/

/** 校验 YYYY-MM-DD（含闰年与大小月） */
export function parseValidIsoDate(raw?: string | null): string | null {
  if (!raw || typeof raw !== 'string') return null
  const m = raw.trim().match(ISO_DATE_RE)
  if (!m) return null
  const year = Number(m[1])
  const month = Number(m[2])
  const day = Number(m[3])
  if (!Number.isInteger(year) || year < 1900 || year > 2199) return null
  if (month < 1 || month > 12 || day < 1 || day > 31) return null
  const check = new Date(Date.UTC(year, month - 1, day))
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() !== month - 1 ||
    check.getUTCDate() !== day
  ) {
    return null
  }
  return `${m[1]}-${m[2]}-${m[3]}`
}

function formatIsoTime(raw?: string | null): string {
  const date = parseValidIsoDate(raw)
  if (!date || !raw) return ''
  const timeMatch = raw.trim().match(/T(\d{2}:\d{2})/)
  return timeMatch ? `${date} ${timeMatch[1]}` : date
}

function formatShortTime(raw?: string | null): string {
  const date = parseValidIsoDate(raw)
  if (!date || !raw) return ''
  const timeMatch = raw.trim().match(/T(\d{2}:\d{2})/)
  return timeMatch ? `${date.slice(5)} ${timeMatch[1]}` : date.slice(5)
}

function pickVisitSortTimestamp(v: Visit): string {
  for (const candidate of [v.endedAt, v.startedAt, v.arrivedAt, v.updatedAt]) {
    if (parseValidIsoDate(candidate)) return candidate!.trim()
  }
  return ''
}

function normalizeUnit(raw?: string | null): string {
  return typeof raw === 'string' ? raw.trim() : ''
}

function normalizeName(raw?: string | null): string {
  return typeof raw === 'string' ? raw.trim().replace(/\s+/g, ' ') : ''
}

function formatRange(low?: string | null, high?: string | null): string {
  const l = (low ?? '').trim()
  const h = (high ?? '').trim()
  if (l && h) return `${l} – ${h}`
  if (l) return `≥ ${l}`
  if (h) return `≤ ${h}`
  return ''
}

function flagLabel(flag?: Reading['flag']): string {
  if (flag === 'HIGH') return '高于本次参考'
  if (flag === 'LOW') return '低于本次参考'
  if (flag === 'NORMAL') return '本次参考内'
  return ''
}

function describePrescription(item: Item): {
  badge: string
  tone: TimelineItemSummary['tone']
  exception: boolean
} {
  const decision = item.document?.decision
  if (item.orderState === 'RETURNED' || decision === 'RETURNED') {
    return { badge: '已退药并退款', tone: 'exception', exception: true }
  }
  if (item.orderState === 'REFUNDED' && (item.rxStage === 'REPLACED' || item.rxStage === 'CLOSED')) {
    return { badge: rxLabels[item.rxStage] + ' · 原方已退款', tone: 'neutral', exception: true }
  }
  if (item.orderState === 'REFUNDED' && decision === 'REJECTED') {
    return { badge: '药房驳回并退款', tone: 'exception', exception: true }
  }
  if (item.orderState === 'REFUNDED') {
    return { badge: '已退款', tone: 'exception', exception: true }
  }
  if (item.orderState === 'VOID') {
    return { badge: '已作废', tone: 'exception', exception: true }
  }
  if (item.orderState === 'DONE') {
    return { badge: '已发药', tone: 'published', exception: false }
  }
  if (item.orderState === 'PAID') {
    const stage = item.rxStage ?? 'REVIEW'
    const badge = stage === 'READY' ? '待取药' :
      stage === 'REVIEW' || stage === 'PREPARING' || stage === 'CHECKING'
        ? rxQueue[stage] : '请向药房核对进度'
    return { badge, tone: 'active', exception: false }
  }
  return { badge: '待缴费', tone: 'pending', exception: false }
}

function buildDisambiguator(item: Item, prefix: string): string {
  const parts = [`${prefix} #${item.id}`]
  const time = formatShortTime(item.updatedAt || item.createdAt)
  if (time) parts.push(time)
  if (item.progress?.barcode) parts.push(`条码 ${item.progress.barcode}`)
  return parts.join(' · ')
}

function isPositiveInt(n: unknown): n is number {
  return typeof n === 'number' && Number.isSafeInteger(n) && n > 0
}

// 重复主键可能属于另一张卡或另一份报告。整组隔离，不能只选第一条。
function duplicateKeys(rows: readonly { id: number }[]) {
  const seen = new Set<number>(), blocked = new Set<number>()
  for (const row of rows) {
    if (!row || !isPositiveInt(row.id)) continue
    if (seen.has(row.id)) blocked.add(row.id)
    seen.add(row.id)
  }
  return blocked
}

export function buildHealthRecords(input: HealthRecordsInput): HealthRecordsModel {
  const offline = !!input.offline
  const pid = input.patientId
  if (!isPositiveInt(pid)) {
    return {
      hasCard: false,
      patientId: null,
      patientName: '',
      patientNameMissing: true,
      offline,
      timeline: [],
      dateOptions: [],
      departmentOptions: [],
      totalPublishedReports: 0,
      totalPrescriptions: 0,
      totalExceptions: 0,
      hasPublishedLab: false,
      comparisons: [],
      uncomparableHints: [],
    }
  }

  const doctorMap = new Map<number, Doctor>()
  for (const d of input.doctors) {
    if (d && isPositiveInt(d.id)) doctorMap.set(d.id, d)
  }

  // 第一层：严格按 patientId 过滤就诊并按 visit.id 去重，绝不按姓名推断
  const blockedVisits = duplicateKeys(input.visits)
  const visitMap = new Map<number, Visit>()
  for (const v of input.visits) {
    if (!v || !isPositiveInt(v.id)) continue
    if (v.patientId !== pid || blockedVisits.has(v.id)) continue
    if (!visitMap.has(v.id)) visitMap.set(v.id, v)
  }

  const ownedVisits = [...visitMap.values()].sort((a, b) => {
    const aDay = parseValidIsoDate(a.visitDay)
    const bDay = parseValidIsoDate(b.visitDay)
    if (aDay && !bDay) return -1
    if (!aDay && bDay) return 1
    if (aDay && bDay && aDay !== bDay) return bDay.localeCompare(aDay)
    const aTs = pickVisitSortTimestamp(a)
    const bTs = pickVisitSortTimestamp(b)
    if (aTs !== bTs) return bTs.localeCompare(aTs)
    return b.id - a.id
  })

  // 从已过滤的本人就诊记录提取就诊人姓名（缺失则显式提示）
  const patientName = ownedVisits.map((v) => (v.realName || '').trim()).find(Boolean) || ''

  // 第二层：严格按 ownedVisit.id 归组医嘱，并按 order.id 去重
  const blockedItems = duplicateKeys(input.orders)
  const ordersByVisit = new Map<number, Item[]>()
  for (const o of input.orders) {
    if (!o || !isPositiveInt(o.id) || blockedItems.has(o.id) || !visitMap.has(o.registerId)) continue
    const list = ordersByVisit.get(o.registerId) ?? []
    list.push(o)
    ordersByVisit.set(o.registerId, list)
  }

  const timeline: TimelineVisitEntry[] = []
  const dateSet = new Set<string>()
  let hasMissingDate = false
  const deptSet = new Set<string>()

  let totalPublishedReports = 0
  let totalPrescriptions = 0
  let totalExceptions = 0
  let hasPublishedLab = false

  // 检验项目编号、项目名称、指标与单位须全部一致。
  interface RawLabPoint {
    orderId: number
    visitId: number
    itemId: number
    itemName: string
    metricName: string
    date: string
    sortKey: string
    timeText: string
    rawValue: string
    numericValue: number
    unit: string
    rangeText: string
    flag?: Reading['flag']
  }
  interface MetricBucket {
    itemId: number
    itemName: string
    metricName: string
    byUnit: Map<string, Map<number, RawLabPoint>>
    skippedReasons: Set<string>
  }
  const metricBuckets = new Map<string, MetricBucket>()
  const getMetricBucket = (itemId: number, itemName: string, metricName: string): MetricBucket => {
    const key = JSON.stringify([itemId, itemName, metricName])
    let bucket = metricBuckets.get(key)
    if (!bucket) {
      bucket = {
        itemId,
        itemName,
        metricName,
        byUnit: new Map(),
        skippedReasons: new Set(),
      }
      metricBuckets.set(key, bucket)
    }
    return bucket
  }

  for (const visit of ownedVisits) {
    const doc = doctorMap.get(visit.doctorId)
    const deptRaw = doc?.department?.trim() || ''
    const docRaw = doc?.name?.trim() || ''
    const room = doc?.room?.trim() || ''
    const validDay = parseValidIsoDate(visit.visitDay)
    const dateKey = validDay ?? 'missing'
    const dateLabel = validDay ?? MISSING_DATE_LABEL
    if (validDay) dateSet.add(validDay)
    else hasMissingDate = true

    const department = deptRaw || MISSING_DEPT_LABEL
    deptSet.add(department)

    const visitMeta = VISIT_STATE_META[visit.visitState] ?? {
      label: '状态待确认',
      tone: 'neutral' as const,
      exception: false,
    }

    const missingNotes: string[] = []
    if (!validDay) missingNotes.push('就诊日期缺失')
    if (!deptRaw || !docRaw) missingNotes.push('科室或医生信息待补充')

    const visitOrders = (ordersByVisit.get(visit.id) ?? []).slice().sort((a, b) => {
      const aT = parseValidIsoDate(a.updatedAt || a.createdAt) ? (a.updatedAt || a.createdAt) : ''
      const bT = parseValidIsoDate(b.updatedAt || b.createdAt) ? (b.updatedAt || b.createdAt) : ''
      if (aT !== bT) return bT.localeCompare(aT)
      return b.id - a.id
    })

    // 检测当前就诊内是否存在同名项目（检查/检验/处置分开统计，处方单独统计）
    const techNameCount = new Map<string, number>()
    const rxNameCount = new Map<string, number>()
    for (const o of visitOrders) {
      const name = normalizeName(o.itemName)
      if (!name) continue
      if (o.kind === 'RX') rxNameCount.set(name, (rxNameCount.get(name) ?? 0) + 1)
      else techNameCount.set(name, (techNameCount.get(name) ?? 0) + 1)
    }

    const publishedReports: TimelineItemSummary[] = []
    const prescriptions: TimelineItemSummary[] = []
    const exceptionItems: TimelineItemSummary[] = []
    let pendingTechCount = 0

    for (const item of visitOrders) {
      const kindLabel = KIND_LABELS[item.kind] ?? '项目'
      const normalizedTitle = normalizeName(item.itemName)
      const title = normalizedTitle || `${kindLabel}项目（名称待补充）`
      const updatedText = formatShortTime(item.updatedAt || item.createdAt)

      if (item.kind === 'RX') {
        const rxMeta = describePrescription(item)
        const duplicateName = normalizedTitle ? (rxNameCount.get(normalizedTitle) ?? 0) > 1 : false
        const summary: TimelineItemSummary = {
          id: item.id,
          visitId: visit.id,
          kind: item.kind,
          kindLabel,
          title,
          badge: rxMeta.badge,
          tone: rxMeta.tone,
          duplicateName,
          disambiguator: duplicateName ? buildDisambiguator(item, '处方') : `处方 #${item.id}`,
          updatedText,
          objectiveMeta: item.quantity > 0 ? `数量 × ${item.quantity}` : '',
          target: { visitId: visit.id, itemId: item.id, tab: 'orders' },
        }
        prescriptions.push(summary)
        totalPrescriptions++
        if (rxMeta.exception) {
          exceptionItems.push({ ...summary })
          totalExceptions++
        }
        continue
      }

      // 医技项目：严格使用 hasPublishedReport 判断是否已发布
      if (hasPublishedReport(item)) {
        const duplicateName = normalizedTitle ? (techNameCount.get(normalizedTitle) ?? 0) > 1 : false
        const readingCount = item.document?.readings?.length ?? 0
        const objectiveMeta =
          item.kind === 'LAB'
            ? readingCount > 0
              ? `含 ${readingCount} 项已发布指标`
              : '已发布文本报告'
            : '报告已发布，点击查看全文与打印'
        const summary: TimelineItemSummary = {
          id: item.id,
          visitId: visit.id,
          kind: item.kind,
          kindLabel,
          title,
          badge: `${kindLabel}已发布`,
          tone: 'published',
          duplicateName,
          disambiguator: duplicateName ? buildDisambiguator(item, '项目') : `项目 #${item.id}`,
          updatedText,
          objectiveMeta,
          target: { visitId: visit.id, itemId: item.id, tab: 'orders' },
        }
        publishedReports.push(summary)
        totalPublishedReports++

        // 仅已发布 LAB 项目的 readings 允许进入历史检验对照候选
        if (item.kind === 'LAB') {
          hasPublishedLab = true
          const readings = item.document?.readings ?? []
          const recordDate = parseValidIsoDate(item.updatedAt)
          const sortTime = item.updatedAt?.trim() || (recordDate ? `${recordDate}T00:00:00` : '')
          const itemIdValid = isPositiveInt(item.itemId)
          const counts = new Map<string, number>()
          for (const reading of readings) {
            const name = normalizeName(reading?.name)
            counts.set(name, (counts.get(name) || 0) + 1)
          }

          for (const reading of readings) {
            const metricName = normalizeName(reading?.name)
            if (!metricName) continue
            const bucket = getMetricBucket(itemIdValid ? item.itemId : 0, title, metricName)
            if (!normalizedTitle || counts.get(metricName) !== 1) {
              bucket.skippedReasons.add(!normalizedTitle ? '检验项目名称缺失，暂不对照' : '同一报告有重名指标，请查看原报告')
              continue
            }
            if (!itemIdValid) {
              bucket.skippedReasons.add('缺少有效检验项目编号，暂不纳入历史对照')
              continue
            }
            if (!recordDate) {
              bucket.skippedReasons.add('缺少有效日期，暂不纳入历史对照')
              continue
            }
            const unit = normalizeUnit(reading?.unit)
            if (!unit) {
              bucket.skippedReasons.add('缺少单位字段，暂不纳入历史对照')
              continue
            }
            const rawValue = typeof reading?.value === 'string' ? reading.value.trim() : ''
            if (!NUMERIC_VALUE_RE.test(rawValue)) {
              bucket.skippedReasons.add(
                rawValue ? `存在非数值结果（${rawValue}），暂不参与数值对照` : '缺少数值结果，暂不纳入历史对照',
              )
              continue
            }
            const numericValue = Number(rawValue)
            if (!Number.isFinite(numericValue)) {
              bucket.skippedReasons.add('存在不可解析数值，暂不参与数值对照')
              continue
            }

            let unitMap = bucket.byUnit.get(unit)
            if (!unitMap) {
              unitMap = new Map()
              bucket.byUnit.set(unit, unitMap)
            }
            if (!unitMap.has(item.id)) {
              unitMap.set(item.id, {
                orderId: item.id,
                visitId: visit.id,
                itemId: item.itemId,
                itemName: title,
                metricName,
                date: recordDate,
                sortKey: `${recordDate}|${sortTime}|${String(item.id).padStart(10, '0')}`,
                timeText: formatShortTime(item.updatedAt) || recordDate,
                rawValue,
                numericValue,
                unit,
                rangeText: formatRange(reading?.low, reading?.high),
                flag: reading?.flag,
              })
            }
          }
        }
        continue
      }

      // 退费 / 退回 / 作废医技项：绝不泄露任何文本或草稿，仅显示安全状态标签
      if (
        item.orderState === 'REFUNDED' ||
        item.orderState === 'RETURNED' ||
        item.orderState === 'VOID'
      ) {
        const label =
          item.orderState === 'RETURNED'
            ? `${kindLabel} · 已退回`
            : item.orderState === 'VOID'
              ? `${kindLabel} · 已作废`
              : `${kindLabel} · 已退费`
        exceptionItems.push({
          id: item.id,
          visitId: visit.id,
          kind: item.kind,
          kindLabel,
          title,
          badge: label,
          tone: 'exception',
          duplicateName: false,
          disambiguator: `项目 #${item.id}`,
          updatedText,
          objectiveMeta: '已撤销或退费，不会生成报告',
          target: { visitId: visit.id, tab: 'fees' },
        })
        totalExceptions++
        continue
      }

      // 其余未发布状态（含 REVIEW / REWORK / COLLECTED / BARCODED / SCHEDULED / SIGNED_IN / RECORDED / UNPAID / PAID / 无正文 DONE）：
      // 严禁读取 item.report、draftText、returnReason 或 readings！
      if (!techComplete(item)) pendingTechCount++
    }

    if (visitMeta.exception) {
      totalExceptions++
    }

    const pendingTechHint =
      pendingTechCount > 0
        ? `另有 ${pendingTechCount} 项检查/检验/处置尚未发布报告（不展示未审核草稿）`
        : ''

    timeline.push({
      id: visit.id,
      patientId: visit.patientId,
      visitDay: validDay ?? '',
      dateKey,
      dateLabel,
      dateMissing: !validDay,
      timeText: formatIsoTime(visit.startedAt || visit.arrivedAt || visit.updatedAt),
      department,
      departmentMissing: !deptRaw,
      doctorName: docRaw || MISSING_DOCTOR_LABEL,
      doctorMissing: !docRaw,
      room,
      visitState: visit.visitState,
      visitStateLabel: visitMeta.label,
      visitTone: visitMeta.tone,
      isCancelledOrException: visitMeta.exception,
      publishedReports,
      prescriptions,
      exceptionItems,
      pendingTechCount,
      pendingTechHint,
      hasPublishedReport: publishedReports.length > 0,
      hasPrescription: prescriptions.length > 0,
      hasException: visitMeta.exception || exceptionItems.length > 0,
      missingNotes,
    })
  }

  // 构建历史检验对照序列与字段不足提示
  const comparisons: LabComparisonSeries[] = []
  const uncomparableHints: LabUncomparableHint[] = []

  const sortedBuckets = [...metricBuckets.entries()].sort((a, b) => a[0].localeCompare(b[0], 'zh-CN'))
  for (const [bucketKey, bucket] of sortedBuckets) {
    const units = [...bucket.byUnit.keys()].sort((a, b) => a.localeCompare(b))
    if (units.length > 1) {
      uncomparableHints.push({
        key: `${bucketKey}:unit-mismatch`,
        itemId: bucket.itemId,
        itemName: bucket.itemName,
        metricName: bucket.metricName,
        reason: `存在不同单位（${units.join('、')}），不同单位未合并对照`,
      })
    }

    for (const unit of units) {
      const pointMap = bucket.byUnit.get(unit)!
      const ordered = [...pointMap.values()].sort((a, b) => a.sortKey.localeCompare(b.sortKey))
      if (ordered.length < 2) {
        if (units.length === 1) {
          uncomparableHints.push({
            key: `${bucketKey}:${unit}:single`,
            itemId: bucket.itemId,
            itemName: bucket.itemName,
            metricName: bucket.metricName,
            reason: `当前仅有 1 次有效数值（${ordered[0]!.rawValue} ${unit}，${ordered[0]!.date}），至少需要 2 次同项目同指标同单位记录方可对照`,
          })
        }
        continue
      }

      const values = ordered.map((p) => p.numericValue)
      const minValue = Math.min(...values)
      const maxValue = Math.max(...values)
      // 长度代表数值绝对量。坐标必须包含零，避免相近的两次数值看起来相差数倍。
      const left = Math.min(0, minValue)
      const span = Math.max(0, maxValue) - left
      const zeroPercent = span === 0 ? 0 : (-left / span) * 100
      if (!Number.isFinite(span)) {
        uncomparableHints.push({ key: bucketKey + ':range:' + unit, itemId: bucket.itemId,
          itemName: bucket.itemName, metricName: bucket.metricName, reason: '数值范围过大，请查看原报告' })
        continue
      }

      // 同日出现多条记录时附加项目编号区分
      const dateCount = new Map<string, number>()
      for (const p of ordered) dateCount.set(p.date, (dateCount.get(p.date) ?? 0) + 1)

      const points: LabComparisonPoint[] = ordered.map((p) => ({
        orderId: p.orderId,
        visitId: p.visitId,
        date: p.date,
        timeText: p.timeText,
        disambiguator: (dateCount.get(p.date) ?? 0) > 1 ? `项目 #${p.orderId}` : '',
        rawValue: p.rawValue,
        numericValue: p.numericValue,
        unit: p.unit,
        rangeText: p.rangeText,
        flag: p.flag,
        flagText: flagLabel(p.flag),
        barStart: span === 0 ? 0 : ((Math.min(0, p.numericValue) - left) / span) * 100,
        barPercent: span === 0 ? 0 : (Math.abs(p.numericValue) / span) * 100,
        target: { visitId: p.visitId, itemId: p.orderId, tab: 'orders' },
      }))

      comparisons.push({
        key: `${bucketKey}:${unit}`,
        itemId: bucket.itemId,
        itemName: bucket.itemName,
        metricName: bucket.metricName,
        unit,
        zeroPercent,
        minValue,
        maxValue,
        points,
      })
    }

    for (const reason of bucket.skippedReasons) {
      uncomparableHints.push({
        key: `${bucketKey}:skip:${reason}`,
        itemId: bucket.itemId,
        itemName: bucket.itemName,
        metricName: bucket.metricName,
        reason,
      })
    }
  }

  const dateOptions = [...dateSet]
    .sort((a, b) => b.localeCompare(a))
    .map((d) => ({ value: d, label: d }))
  if (hasMissingDate) {
    dateOptions.push({ value: 'missing', label: MISSING_DATE_LABEL })
  }

  const departmentOptions = [...deptSet].sort((a, b) => {
    if (a === MISSING_DEPT_LABEL) return 1
    if (b === MISSING_DEPT_LABEL) return -1
    return a.localeCompare(b, 'zh-CN')
  })

  return {
    hasCard: true,
    patientId: pid,
    patientName: patientName || MISSING_PATIENT_LABEL,
    patientNameMissing: !patientName,
    offline,
    timeline,
    dateOptions,
    departmentOptions,
    totalPublishedReports,
    totalPrescriptions,
    totalExceptions,
    hasPublishedLab,
    comparisons,
    uncomparableHints,
  }
}

export function filterHealthTimeline(
  entries: readonly TimelineVisitEntry[],
  filter: HealthRecordsFilter,
): TimelineVisitEntry[] {
  return entries.filter((entry) => {
    if (filter.from || filter.to) {
      if (entry.dateMissing || (filter.from && entry.dateKey < filter.from) ||
        (filter.to && entry.dateKey > filter.to)) return false
    }
    if (filter.date !== 'all' && filter.date !== 'range' && entry.dateKey !== filter.date) return false
    if (filter.department !== 'all' && entry.department !== filter.department) return false
    if (filter.kind === 'reports' && !entry.hasPublishedReport) return false
    if (filter.kind === 'rx' && !entry.hasPrescription) return false
    if (filter.kind === 'exception' && !entry.hasException) return false
    return true
  })
}

import type { Doctor, Visit } from '../../types'
import { checkInWindow, formatTicket, isTimedSlot } from '../../appointments.ts'
export { checkInWindow, formatTicket, isTimedSlot }

export type ArrivalStage =
  | 'HIDDEN'
  | 'FUTURE'
  | 'EARLY'
  | 'OPEN'
  | 'LATE'
  | 'SUSPENDED'
  | 'WAITING'
  | 'REQUEUED'
  | 'CALLED'
  | 'IN_VISIT'
  | 'NO_SHOW'
  | 'EXPIRED'
  | 'CANCELLED'
  | 'PENDING_STATE'

export interface ArrivalInput {
  visit: Visit
  doctor?: Doctor | null
  substitute?: Doctor | null
  activePatientId: number | null | undefined
  offline?: boolean
  syncing?: boolean
  busy?: boolean
  hasOrders?: boolean
}

export interface ArrivalView {
  visible: boolean
  stage: ArrivalStage
  urgent: boolean
  stale: boolean
  badge: string
  meta: string
  headline: string
  nextStep: string
  substituteText: string
  staleNotice: string
  canCheckIn: boolean
  checkInLabel: string
  canRemind: boolean
  remindLabel: string
  canReschedule: boolean
  rescheduleLabel: string
  announceKey: string
  announceText: string
}

function hiddenView(key: string): ArrivalView {
  return {
    visible: false,
    stage: 'HIDDEN',
    urgent: false,
    stale: false,
    badge: '',
    meta: '',
    headline: '',
    nextStep: '',
    substituteText: '',
    staleNotice: '',
    canCheckIn: false,
    checkInLabel: '我已到院，报到',
    canRemind: false,
    remindLabel: '添加日历 · 提前30分钟提醒',
    canReschedule: false,
    rescheduleLabel: '选择替诊或改期',
    announceKey: key,
    announceText: '',
  }
}

export function buildArrivalView(input: ArrivalInput): ArrivalView {
  const { visit, doctor, substitute, activePatientId } = input
  const offline = !!input.offline
  const syncing = !!input.syncing
  const busy = !!input.busy
  const hasOrders = !!input.hasOrders

  // Strict identity guard: never render or expose actions for a mismatched card.
  if (activePatientId == null || visit.patientId !== activePatientId) {
    return hiddenView('hidden-mismatch-' + visit.id)
  }

  if (visit.visitState === 'FINISHED') {
    return hiddenView('hidden-finished-' + visit.id)
  }

  if (visit.visitState === 'IN_VISIT' && hasOrders) {
    return hiddenView('hidden-orders-' + visit.id)
  }

  const stale = offline || syncing
  const staleNotice = offline
    ? '网络已断开，请以现场叫号为准。联网后自动更新。'
    : syncing
      ? '正在重新同步，请以现场叫号为准。'
      : ''

  const ticketText = formatTicket(visit.queueNo)
  const room = doctor?.id === visit.doctorId ? doctor.room?.trim() || '' : ''
  const slot = visit.slotCode
  const isWalkIn = slot === 'WALK_IN'
  const timed = isTimedSlot(slot)
  const canAct = !stale && !busy

  let stage: ArrivalStage = 'PENDING_STATE'
  let urgent = false
  let badge = '状态待确认'
  let meta = ''
  let headline = '当前就诊状态正在核对，请稍后刷新查看。'
  let nextStep = ''
  let substituteText = ''
  let canCheckIn = false
  let canRemind = false
  let canReschedule = false

  if (visit.visitState === 'CANCELLED') {
    stage = 'CANCELLED'
    badge = '已退号'
    headline = '本次已退号，无需报到。'
    nextStep = '退款情况请查看就诊详情中的本次费用。'
  } else if (visit.visitState === 'EXPIRED') {
    stage = 'EXPIRED'
    urgent = true
    badge = '未接诊过期'
    headline = '已报到，当日未接诊。'
    nextStep = '请携带凭证号 ' + ticketText + ' 前往一楼挂号窗口核对退费。'
  } else if (visit.visitState === 'NO_SHOW' || (visit.visitState === 'BOOKED' && visit.arrivalStatus === 'EXPIRED')) {
    stage = 'NO_SHOW'
    urgent = true
    badge = '已过就诊日'
    headline = '预约未报到，已过就诊日。'
    nextStep = '如需核对退费，请携带凭证号 ' + ticketText + ' 联系一楼挂号窗口。'
  } else if (visit.visitState === 'BOOKED' && visit.arrivalStatus === 'SUSPENDED') {
    // Suspension always wins over OPEN / WALK_IN / EARLY / FUTURE.
    stage = 'SUSPENDED'
    urgent = true
    badge = '临时停诊'
    headline = '医生临时停诊，当前不可报到。'
    nextStep = '可改约或全额退号。就诊日结束后仍未处理会自动退款。'
    if (substitute?.name) {
      substituteText = '建议改约 ' + substitute.name + '医生，费用以确认页为准。'
    }
    canReschedule = canAct
  } else if (visit.visitState === 'BOOKED' && visit.arrivalStatus === 'LATE') {
    stage = 'LATE'
    urgent = true
    badge = '需窗口补报到'
    meta = timed ? '原报到窗口 ' + checkInWindow(slot) : ''
    headline = '已过自助报到时间。'
    nextStep = '请携带凭证号 ' + ticketText + ' 到一楼挂号窗口办理补报到。'
  } else if (visit.visitState === 'BOOKED' && visit.arrivalStatus === 'OPEN') {
    stage = 'OPEN'
    badge = '现在可报到'
    meta = isWalkIn ? '当日现场号' : timed ? '报到时间 ' + checkInWindow(slot) : ''
    headline = '到院后报到，才开始排队'
    nextStep = '挂号已付，不会重复收费。'
    canCheckIn = canAct
  } else if (visit.visitState === 'BOOKED' && (visit.arrivalStatus === 'FUTURE' || visit.arrivalStatus === 'EARLY')) {
    const isFuture = visit.arrivalStatus === 'FUTURE'
    stage = isFuture ? 'FUTURE' : 'EARLY'
    badge = isFuture ? '未到就诊日' : '暂未到报到时间'
    if (timed) {
      const win = checkInWindow(slot)
      meta = win
      headline = (isFuture ? '就诊当天 ' : '今天 ') + win + ' 可报到'
      canRemind = true
    } else if (isWalkIn) {
      meta = '当日现场号'
      headline = '当前尚未开放报到，请留意诊室通知。'
      nextStep = '开放报到后此处会显示报到按钮。'
    } else {
      headline = isFuture ? '尚未到就诊日，暂不可报到。' : '尚未到报到时间，请稍候。'
      nextStep = '开放报到后此处会显示报到按钮。'
    }
  } else if (visit.visitState === 'CALLED') {
    stage = 'CALLED'
    urgent = true
    badge = '正在叫号'
    meta = '凭证 ' + ticketText
    if (room) {
      headline = ticketText + ' 请到 ' + room
      nextStep = '到诊室后请出示就诊凭证。'
    } else {
      headline = '已叫到 ' + ticketText
      nextStep = '请查看现场大屏或咨询导诊台。'
    }
  } else if (visit.visitState === 'WAITING') {
    const requeued = (visit.skippedCount || 0) > 0
    stage = requeued ? 'REQUEUED' : 'WAITING'
    urgent = requeued
    badge = requeued ? '过号已重排' : '候诊中'
    const ahead = visit.ahead != null && Number.isInteger(visit.ahead) && visit.ahead >= 0 ? visit.ahead : null
    meta = ahead == null ? '前方人数待更新' : '前方 ' + ahead + ' 人'
    const queue = ahead == null ? meta : ahead === 0 ? '已排在队首' : '前方还有 ' + ahead + ' 人'
    headline = requeued ? '过号后已重新排队，' + queue + '。无需重新挂号。' : queue
    nextStep = ahead === 0
      ? '仍需等待医生叫号，请在诊室附近等候。'
      : requeued ? '无需再次缴费，请留意下一次叫号。' : '请在诊室附近留意叫号。'
  } else if (visit.visitState === 'IN_VISIT') {
    stage = 'IN_VISIT'
    badge = '接诊中'
    headline = '医生已接诊，请按诊室提示配合就诊。'
  }

  // A stale snapshot is not a live queue. Suppress both visual and spoken directives.
  if (stale) {
    urgent = canRemind = false
    badge = '待同步'
    meta = headline = nextStep = substituteText = ''
  }
  const announceText = stale
    ? staleNotice
    : [headline.includes(ticketText) ? '' : ticketText, stage === 'OPEN' ? meta : '', headline, nextStep]
        .filter(Boolean).join(' ')
  // An unchanged poll keeps the same DOM node. A genuine recall must be announced even
  // if the wording has not changed. Never re-announce stale events during an outage.
  const announceKey = [activePatientId, visit.id, stage, announceText,
    !stale && stage === 'CALLED' ? visit.calledAt : ''].join('|')

  return {
    visible: true,
    stage,
    urgent,
    stale,
    badge,
    meta,
    headline,
    nextStep,
    substituteText,
    staleNotice,
    canCheckIn,
    checkInLabel: '我已到院，报到',
    canRemind,
    remindLabel: '添加日历 · 提前30分钟提醒',
    canReschedule,
    rescheduleLabel: '选择替诊或改期',
    announceKey,
    announceText,
  }
}

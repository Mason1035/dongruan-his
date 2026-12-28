import type { Actor, Visit } from './types'

export interface Slot {
  code: string
  remaining: number
  elapsed: boolean
  offered: boolean
}
export interface Availability {
  id: number
  department: string
  name: string
  room: string
  fee: number
  title: string
  remaining: number
  suspended: boolean
  slots: Slot[]
}
export interface ScheduleDay {
  day: string
  doctors: Availability[]
}
export type Choice = { doctorId: number; day: string; slot: string; doctorName: string; department: string }
export function clock(code: string, offset = 0) {
  const t = Number(code.slice(0, 2)) * 60 + Number(code.slice(3)) + offset
  return [Math.floor(t / 60), t % 60].map((n) => String(n).padStart(2, '0')).join(':')
}
export const formatTicket = (n: number) => 'A' + String(n).padStart(3, '0')

// 分时号在同一就诊日内开放，显示范围只用于说明，能否报到由服务器决定。
export function isTimedSlot(code?: string | null): code is string {
  return !!code && /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(code) && code >= '00:30' && code < '23:00'
}
export function checkInWindow(code: string) {
  return isTimedSlot(code) ? clock(code, -30) + '–' + clock(code, 60) : ''
}
export function slotText(code?: string | null) {
  if (code !== 'WALK_IN' && !isTimedSlot(code)) return ''
  return code === 'WALK_IN' ? '当日现场号' : code + '–' + clock(code, 30)
}
export function dateText(day: string) {
  return (
    Number(day.slice(5, 7)) +
    '月' +
    Number(day.slice(-2)) +
    '日 周' +
    '日一二三四五六'[new Date(day + 'T12:00:00').getDay()]
  )
}
export function arrivalHint(v: Visit) {
  if (v.arrivalStatus === 'SUSPENDED') return '医生临时停诊。可改约同科医生或其他日期，也可全额退号。当天未处理会自动退款。'
  if (v.visitState === 'EXPIRED') return '已报到，挂号当日未接诊。请联系一楼挂号窗口核对退费。'
  if (v.arrivalStatus === 'EXPIRED' || v.visitState === 'NO_SHOW')
    return '已过就诊日，如需核对退费请联系挂号窗口。'
  if (v.arrivalStatus === 'LATE') return '已过自助报到时间，请到一楼挂号窗口补报到。'
  if (v.visitState !== 'BOOKED' || !v.slotCode) return ''
  if (v.slotCode === 'WALK_IN') return '到达医院后，请在这里报到。报到后才会进入候诊队列。'
  if (!isTimedSlot(v.slotCode)) return '请向挂号窗口核对预约时间。'
  return (
    (v.arrivalStatus === 'FUTURE' ? '就诊当天 ' : v.arrivalStatus === 'EARLY' ? '今天 ' : '') +
    checkInWindow(v.slotCode) +
    ' 可自助报到，请按预约时段到院。'
  )
}

export const alreadyCheckedIn = '已报到，请留意叫号，无需重复操作。'
// A confirmation dialog can outlive a card switch, a cancellation or another check-in.
export function arrivalIssue(
  selected: Visit,
  latest: Visit | undefined,
  actor: Pick<Actor, 'role' | 'patientId'> | undefined,
): string {
  const counter = actor?.role === 'REG' || actor?.role === 'ADMIN'
  if (!counter && (actor?.role !== 'PATIENT' || !actor.patientId || actor.patientId !== selected.patientId))
    return '就诊人已切换，请重新选择预约。'
  if (!latest || latest.id !== selected.id || latest.patientId !== selected.patientId)
    return '当前列表没有这笔预约，请刷新核对。'
  if (latest.visitState === 'WAITING' || latest.visitState === 'CALLED')
    return alreadyCheckedIn
  if (latest.visitState !== 'BOOKED') return '就诊状态已更新，当前无需报到。'
  if (latest.arrivalStatus === 'SUSPENDED') return '医生临时停诊，请改约或退号。'
  if (latest.arrivalStatus === 'LATE' && !counter) return '已过自助报到时间，请到一楼挂号窗口补报到。'
  if (latest.arrivalStatus !== 'OPEN' && latest.arrivalStatus !== 'LATE') return '当前不可报到，请核对报到时间。'
  if (selected.bookingRevision !== latest.bookingRevision || selected.doctorId !== latest.doctorId ||
      selected.visitDay !== latest.visitDay || selected.slotCode !== latest.slotCode ||
      selected.arrivalStatus !== latest.arrivalStatus || selected.visitState !== latest.visitState)
    return '预约已变更，请核对后重新报到。'
  return ''
}

// Calendar files are generated only on explicit request. No identifiers, specialty,
// diagnosis, doctor name, patient name or session links leave the patient page.
function stamp(at: Date) {
  return at.toISOString().slice(0, 19).replace(/[-:]/g, '') + 'Z'
}
export function reminder(day: string, code: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day) || !isTimedSlot(code)) return
  const start = new Date(day + 'T' + code + ':00+08:00')
  if (Number.isNaN(start.getTime())) return
  const nonce = Array.from(crypto.getRandomValues(new Uint32Array(4)))
    .map((n) => n.toString(16))
    .join('-')
  return [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    'PRODID:-//Dongruan//Appointment 3.0//ZH',
    'CALSCALE:GREGORIAN',
    'BEGIN:VEVENT',
    'UID:' + nonce + '@dongruan-his.invalid',
    'DTSTAMP:' + stamp(new Date()),
    'DTSTART:' + stamp(start),
    'DTEND:' + stamp(new Date(start.getTime() + 30 * 60000)),
    'SUMMARY:门诊预约提醒',
    'CLASS:PRIVATE',
    'DESCRIPTION:到院后请在东软云医疗报到，时间以患者端为准。',
    'BEGIN:VALARM',
    'ACTION:DISPLAY',
    'TRIGGER:-PT30M',
    'DESCRIPTION:请核对预约，到院后报到。',
    'END:VALARM',
    'END:VEVENT',
    'END:VCALENDAR',
    '',
  ].join('\r\n')
}

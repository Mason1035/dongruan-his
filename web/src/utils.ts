import type { Role, Kind, Visit, Item } from './types'
import { formatTicket } from './appointments'
import { ElMessage, ElMessageBox } from 'element-plus'
export const roles: Record<Role, string> = {
  MANAGER: '运营管理员',
  ADMIN: '系统管理员 · root',
  REG: '挂号收费员',
  DOCTOR: '门诊医生',
  CHECK: '检查医生',
  LAB: '检验医生',
  NURSE: '门诊护士',
  TREAT: '处置医生',
  PHARMACY: '药房管理员',
  PATIENT: '患者',
}
export const roleIcon: Record<Role, string> = {
  MANAGER: 'LayoutDashboard',
  ADMIN: 'ShieldCheck',
  REG: 'TicketCheck',
  DOCTOR: 'Stethoscope',
  CHECK: 'ScanHeart',
  LAB: 'FlaskConical',
  NURSE: 'HeartPulse',
  TREAT: 'Syringe',
  PHARMACY: 'Pill',
  PATIENT: 'UserRound',
}
export const kinds: Record<Kind, string> = { CHECK: '检查', LAB: '检验', TREAT: '处置', RX: '处方' }
export const states = {
  BOOKED: '待报到',
  NO_SHOW: '未报到',
  EXPIRED: '已过期未接诊',
  WAITING: '候诊中',
  CALLED: '已叫号',
  IN_VISIT: '接诊中',
  FINISHED: '已结诊',
  CANCELLED: '已退号',
}
export const orderStates = {
  UNPAID: '待缴费',
  PAID: '待执行',
  DONE: '已完成',
  VOID: '已作废',
  REFUNDED: '已退费',
  RETURNED: '已退药',
}
import { rxLabels } from './views/rx/stages'
export const status = (o: Item) =>
  o.kind === 'RX' && o.orderState === 'PAID'
    ? (o.rxStage ? rxLabels[o.rxStage] : '待审方')
    : o.kind === 'RX' && o.orderState === 'REFUNDED' && o.rxStage
      ? rxLabels[o.rxStage] + (o.rxStage === 'REFUNDED' ? '' : ' · 已退费')
    : o.kind === 'RX' && o.orderState === 'DONE'
      ? '已发药'
      : orderStates[o.orderState]
export { formatFen as money } from './amount'
export const num = (n: number) => n.toLocaleString('zh-CN')
export const ticket = formatTicket
export const vid = (n: number) => 'MZ' + String(n).padStart(6, '0')
export const time = (t?: string | null) => t?.slice(11, 16) || '—'
export const pad = (n: number) => String(n).padStart(2, '0')
export const addDay = (day: string, n: number) => {
  let d = new Date(day + 'T12:00:00')
  d.setDate(d.getDate() + n)
  return [d.getFullYear(), pad(d.getMonth() + 1), pad(d.getDate())].join('-')
}
export const dateLabel = (day: string) => {
  let d = new Date(day + 'T12:00:00')
  return (
    d.getFullYear() +
    '年' +
    (d.getMonth() + 1) +
    '月' +
    d.getDate() +
    '日  星期' +
    '日一二三四五六'[d.getDay()]
  )
}
export const matches = (v: Visit, q: string) =>
  [v.realName, ticket(v.queueNo), vid(v.id), String(v.patientId)].some((f) =>
    f.toLowerCase().includes(q.trim().toLowerCase()),
  )
export const requestKey = () => Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-')
let latestSuccess: ReturnType<typeof ElMessage.success> | undefined
export function success(message: string) {
  latestSuccess?.close()
  latestSuccess = ElMessage.success({ message, duration: 1800, showClose: true })
}
export function problem(e: unknown) {
  ElMessage.error({
    message: e instanceof Error ? e.message : '请求未完成，请重试',
    duration: 3400,
    showClose: true,
  })
}
export async function confirm(text: string, title: string, action = '确认') {
  try {
    await ElMessageBox.confirm(text, title, {
      confirmButtonText: action,
      cancelButtonText: '取消',
      closeOnClickModal: false,
      autofocus: true,
    })
    return true
  } catch {
    return false
  }
}
export function csvYuan(fen: number) {
  return (fen / 100).toFixed(2)
}

export function csv(title: string, rows: (string | number)[][]) {
  let data = rows
    .map((row) =>
      row
        .map((c) => {
          let val = String(c)
          if (typeof c === 'string' && /^\s*[=+@-]/.test(c) && !/^-\d{1,14}\.\d{2}$/.test(c)) val = "'" + val
          return '"' + val.replaceAll('"', '""') + '"'
        })
        .join(','),
    )
    .join('\r\n')
  let link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob(['\ufeff' + data], { type: 'text/csv;charset=utf-8' }))
  link.download = title + '.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 2000)
}

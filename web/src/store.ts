import { usableStock } from './types'
import { defineStore } from 'pinia'
import { pendingKey, type Intent } from './payments'
import { ref, computed } from 'vue'
import { ElMessageBox } from 'element-plus'
import { alreadyCheckedIn, arrivalIssue, slotText } from './appointments'
import { api, clear, signIn, token } from './api'
import { success, problem, confirm, ticket, roles, vid, money } from './utils'
import type { Role, Hello, Actor, Board, Doctor, Visit, Item, Reading } from './types'

export const useHis = defineStore('his', () => {
  const checkout = ref<Intent>()
  const focusSlot = ref(''),
    rescheduleVisit = ref<Visit>()
  function moveBooking(v: Visit) {
    openRegistration(v.doctorId, v.visitDay)
    rescheduleVisit.value = v
  }
  async function switchCard(card: number) {
    const result = await api<{ token: string }>('/account/switch', { card })
    reset()
    signIn(result.token)
    await init()
  }
  let arrivalPrompt: symbol | undefined
  async function checkIn(v: Visit) {
    if (arrivalPrompt || busy.value) return false
    const selected = { ...v }
    const session = sessionNumber.value
    const tab = token()
    function valid() {
      if (!tab || tab !== token() || session !== sessionNumber.value || busy.value) return false
      const issue = offline.value || !navigator.onLine
        ? '排队状态尚未同步，请联网刷新后再报到。'
        : arrivalIssue(selected, visit(selected.id), data.value?.actor)
      if (issue) {
        if (issue === alreadyCheckedIn) success(issue)
        else problem(new Error(issue))
      }
      return !issue
    }
    if (!valid()) return false
    const doc = doctor(selected.doctorId)
    const identity = [selected.realName, doc?.department, doc?.name, ticket(selected.queueNo)].filter(Boolean).join(' · ')
    const time = [selected.visitDay, slotText(selected.slotCode), doc?.room].filter(Boolean).join(' ')
    const prompt = Symbol()
    arrivalPrompt = prompt
    try {
      const ok = await confirm(
        identity + '\n' + time + '\n请确认就诊人已到院。确认后将进入该诊室的候诊队列。',
        '确认到院报到',
        '确认报到',
      )
      if (!ok || arrivalPrompt !== prompt || !valid()) return false
    } finally {
      if (arrivalPrompt === prompt) arrivalPrompt = undefined
    }
    return act(
      '/appointments/' + selected.id + '/check-in',
      { revision: selected.bookingRevision },
      '已报到，请留意叫号',
    )
  }
  const paymentRevision = ref(0)
  function unpaidFor(id: number) {
    return workingOrders.value.filter((o) => o.registerId === id && o.orderState === 'UNPAID')
  }
  function payTogether(id: number) {
    const choices = unpaidFor(id)
    if (!choices.length) return
    checkout.value = {
      registerId: id,
      choices,
      label: '门诊合并缴费',
      amount: choices.reduce((n, o) => n + o.unitPrice * o.quantity, 0),
    }
  }
  function payLine(order: Item) {
    checkout.value = {
      registerId: order.registerId,
      orderId: order.id,
      amount: order.unitPrice * order.quantity,
      label: order.itemName + ' × ' + order.quantity,
    }
  }
  const hello = ref<Hello>(),
    data = ref<Board>(),
    day = ref(''),
    pending = ref(false),
    offline = ref(false),
    loading = ref(true)
  const show = ref(''),
    detailId = ref(0),
    detailOrderId = ref(0),
    traceId = ref(0),
    detailTab = ref(''),
    focusDay = ref(''),
    error = ref(''),
    busy = ref(false)
  const sessionNumber = ref(0),
    focusDoctor = ref(0)
  const role = computed(() => data.value?.actor.role || 'PATIENT')
  const board = computed(() => data.value!)
  const visits = computed(() => data.value?.visits || [])
  const departments = computed(() => [...new Set(data.value?.doctors.map((d) => d.department))])
  const doctorMap = computed(
    () => new Map([...(data.value?.pastDoctors || []), ...(data.value?.doctors || [])].map((d) => [d.id, d])),
  )
  // Keep daily analytics scoped to the selected day. Only open work can span days.
  const workingVisits = computed(() => visits.value.concat(data.value?.carryVisits || []))
  const patientMap = computed(() => new Map(workingVisits.value.map((v) => [v.id, v])))
  const orders = computed(() => board.value?.orders || [])
  const workingOrders = computed(() => orders.value.concat(data.value?.carryOrders || []))
  const available = computed(() => board.value?.doctors.filter((d) => d.remaining > 0) || [])
  const today = computed(() => board.value?.today || hello.value?.today || '')
  const drugs = computed(() => data.value?.drugs || [])
  const events = computed(() => data.value?.events || [])
  const low = computed(() => drugs.value.filter((d) => usableStock(d) <= d.thresholdQty))
  const live = computed(() =>
    visits.value.filter(
      (v) => !['FINISHED', 'CANCELLED', 'BOOKED', 'NO_SHOW', 'EXPIRED'].includes(v.visitState),
    ),
  )
  const can = (...roles: Role[]) => role.value === 'ADMIN' || roles.includes(role.value)
  const doctor = (id: number) => doctorMap.value.get(id) as Doctor
  const visit = (id: number) => patientMap.value.get(id)
  const needs = computed(() => orders.value.filter((o) => o.orderState === 'PAID'))
  let counter = 0
  function openRegistration(doc = 0, date = today.value, slot = '') {
    rescheduleVisit.value = undefined
    focusSlot.value = slot
    focusDoctor.value = doc
    focusDay.value = date
    show.value = 'register'
  }
  function view(id: number, tab = '', orderId = 0) {
    detailOrderId.value = orderId
    detailId.value = id
    detailTab.value = tab
  }
  async function refresh(target = day.value, silent = false) {
    let seq = ++counter
    if (!silent) pending.value = true
    try {
      const res = await api<Board>('/board' + (target ? '?day=' + target : ''))
      if (seq !== counter) return
      if (target === day.value && day.value === data.value?.today && target !== res.today) {
        await refresh(res.today, silent)
        return
      }
      day.value = res.day
      data.value = res
      offline.value = !navigator.onLine
    } catch (e) {
      if (seq === counter) {
        offline.value = true
        if (!silent) throw e
      }
    } finally {
      if (seq === counter) pending.value = false
    }
  }
  async function pickDay(d: string) {
    if (!d) return
    try {
      await refresh(d)
    } catch (e) {
      problem(e)
    }
  }
  function reset() {
    if (arrivalPrompt) {
      arrivalPrompt = undefined
      ElMessageBox.close()
    }
    counter++
    clear()
    checkout.value = undefined
    sessionStorage.removeItem(pendingKey)
    focusSlot.value = ''
    rescheduleVisit.value = undefined
    focusDoctor.value = 0
    focusDay.value = detailTab.value = ''
    data.value = undefined
    show.value = ''
    day.value = ''
    detailId.value = detailOrderId.value = 0
    traceId.value = 0
    sessionNumber.value++
    pending.value = false
    offline.value = false
  }
  async function login(account: string, password: string) {
    const signed = await api<{ token: string; actor: Actor }>('/login', { account, password })
    if (token()) await api('/logout', {}).catch(() => {})
    reset()
    signIn(signed.token)
    await refresh()
  }
  async function init() {
    loading.value = true
    error.value = ''
    try {
      hello.value = await api<Hello>('/hello')
      if (token()) {
        await refresh()
        const no = sessionStorage.getItem(pendingKey)
        if (no) checkout.value = { resume: no, label: '恢复支付单', amount: 0 }
      }
    } catch (e) {
      if (!hello.value || token()) error.value = (e as Error).message
    } finally {
      loading.value = false
    }
  }
  async function logout() {
    try {
      await api('/logout', {})
    } catch {}
    reset()
  }
  async function act(path: string, body: unknown, message: string, method = 'POST') {
    if (busy.value) return false
    busy.value = true
    try {
      await api(path, body, method)
      success(message)
      return true
    } catch (e) {
      problem(e)
      return false
    } finally {
      await refresh(day.value, true)
      busy.value = false
    }
  }
  async function transition(v: Visit, action: string, openOnStart=true) {
    const titles: Record<string, string> = {
      call: '叫号',
      skip: '重新候诊',
      start: '开始接诊',
      finish: '结诊',
      cancel: '退号并退款',
    }
    const label = titles[action] || '操作'
    let prompt = ticket(v.queueNo) + '　' + v.realName + '，确定' + label + '吗？'
    if (action === 'cancel') {
      const doc = doctor(v.doctorId)
      prompt =
        v.realName +
        ' · ' +
        doc.department +
        ' · ' +
        doc.name +
        '\n' +
        v.visitDay +
        ' ' +
        slotText(v.slotCode) +
        '\n将释放号源，' +
        (v.registrationFee ? money(v.registrationFee) : '挂号费') +
        '将原路退回模拟账户。'
    }
    if (action === 'skip') prompt += ' 过号后会排到本诊室队尾。'
    if (
      ['finish', 'cancel', 'skip'].includes(action) &&
      !(await confirm(prompt, label, action === 'cancel' ? '确认退号' : label))
    )
      return false
    const ok = await act(
      '/visits/' + v.id + '/transition',
      { action, revision: v.bookingRevision },
      label + '成功',
    )
    if (ok && action === 'start' && openOnStart) view(v.id, 'note')
    return ok
  }
  async function handle(o: Item, action: string, text = '', readings?: Reading[]) {
    const titles: Record<string, string> = {
      refund: '退费',
      dispense: '确认发药',
      return: '退药并退款',
      reject: '驳回并退款',
      void: '作废',
      report: '提交结果',
    }
    const name = titles[action] || '确认'
    const recipient = visit(o.registerId)
    const customer = recipient ? ticket(recipient.queueNo) + '　' + recipient.realName + '　' : ''
    const reference = (o.kind === 'RX' ? '处方 #' : '项目 #') + o.id
    if (
      action !== 'report' &&
      !(await confirm(
        customer +
          vid(o.registerId) +
          '\n' +
          reference +
          '　' +
          o.itemName +
          ' × ' +
          o.quantity +
          '，金额 ¥' +
          ((o.quantity * o.unitPrice) / 100).toFixed(2) +
          '。\n' +
          (['return', 'refund', 'reject'].includes(action)
            ? '确认后按原模拟支付渠道退款。'
            : '请核对后继续。'),
        name,
        name,
      ))
    )
      return false
    return await act('/visits/' + o.registerId + '/orders/' + o.id, { action, text, readings }, name + '成功')
  }
  return {
    checkout,
    paymentRevision,
    payLine,
    payTogether,
    unpaidFor,
    hello,
    data,
    board,
    day,
    pending,
    offline,
    error,
    loading,
    sessionNumber,
    role,
    visits,
    departments,
    doctor,
    visit,
    available,
    today,
    orders,
    workingOrders,
    workingVisits,
    drugs,
    events,
    needs,
    low,
    live,
    restricted:(key:string)=>!!data.value?.restricted?.includes(key),
    can,
    roles,
    view,
    detailId,
    detailOrderId,
    traceId,
    detailTab,
    show,
    focusDay,
    focusDoctor,
    openRegistration,
    focusSlot,
    rescheduleVisit,
    moveBooking,
    checkIn,
    switchCard,
    busy,
    act,
    handle,
    transition,
    init,
    refresh,
    pickDay,
    login,
    logout,
    reset,
  }
})

export interface Nav {
  key: string
  label: string
  icon: string
  roles: Role[]
  group: string
}
export const nav: Nav[] = [
  { key: 'corrections', label: '病历与报告更正', icon:'ClipboardCheck', roles: [], group: '运营管理' },
  { key: 'cases', label: '随访与医技提醒', icon:'Bell', roles: ['DOCTOR'], group: '门诊业务' },
  { key: 'machines', label: '检查设备排班', icon:'CalendarDays', roles: ['CHECK'], group: '门诊业务' },
  { key:'pricing', label:'药品调价', icon:'ReceiptText', roles:['MANAGER'], group:'运营管理' },
  { key:'experience', label:'就诊评价与出诊介绍', icon:'Star', roles:['MANAGER'], group:'运营管理' },
  { key: 'approvals', label: '采购审批', icon: 'ClipboardList', roles: ['MANAGER'], group: '运营管理' },
  { key: 'operations', label: '运营中心', icon: 'LayoutDashboard', roles: ['MANAGER'], group: '综合管理' },
  { key: 'insights', label: '运营大屏', icon: 'Activity', roles: ['MANAGER'], group: '综合管理' },
  { key:'governance', label:'权限与系统运行', icon:'ShieldCheck', roles:[], group:'管理工具' },
  { key: 'staff', label: '工号与授权', icon: 'UsersRound', roles: [], group: '综合管理' },
  { key: 'directory', label: '科室与医生', icon: 'Stethoscope', roles: ['MANAGER'], group: '综合管理' },
  { key: 'tariff', label: '收费项目', icon: 'ReceiptText', roles: ['MANAGER'], group: '综合管理' },
  { key: 'templates', label: '临床模板', icon: 'ClipboardList', roles: ['MANAGER'], group: '综合管理' },
  { key: 'cards', label: '就诊卡补发', icon: 'WalletCards', roles: [], group: '综合管理' },
  { key: 'knowledge', label: '导诊知识库', icon: 'MessageCircle', roles: ['MANAGER'], group: '综合管理' },
  { key: 'assistant-config', label: '云医助手配置', icon: 'Sparkles', roles: [], group: '综合管理' },
  { key: 'settings', label: '服务设置', icon: 'Megaphone', roles: ['MANAGER'], group: '综合管理' },
  { key: 'security', label: '登录与审计', icon: 'ShieldCheck', roles: [], group: '综合管理' },
  { key: 'inbox', label: '消息中心', icon: 'Bell', roles: ['PATIENT'], group: '患者服务' },
  { key: 'records', label: '就诊档案', icon: 'FolderClock', roles: ['PATIENT'], group: '患者服务' },
  { key: 'profile', label: '个人中心', icon: 'UserRound', roles: ['PATIENT'], group: '患者服务' },
  { key: 'home', label: '门诊总览', icon: 'LayoutDashboard', roles: ['REG', 'DOCTOR'], group: '工作空间' },
  { key: 'patient', label: '我的就诊', icon: 'FileHeart', roles: ['PATIENT'], group: '患者服务' },
  { key: 'queue', label: '门诊队列', icon: 'UsersRound', roles: ['REG', 'DOCTOR'], group: '工作空间' },
  {
    key: 'schedule',
    label: '出诊排班',
    icon: 'CalendarDays',
    roles: ['DOCTOR', 'REG', 'MANAGER'],
    group: '工作空间',
  },
  { key: 'billing', label: '挂号收费', icon: 'WalletCards', roles: ['REG'], group: '门诊业务' },
  { key: 'triage', label: '门诊分诊', icon: 'HeartPulse', roles: ['NURSE'], group: '门诊业务' },
  { key: 'clinic', label: '医生诊室', icon: 'Stethoscope', roles: ['DOCTOR'], group: '门诊业务' },
  {
    key: 'tests',
    label: '医技执行',
    icon: 'FlaskConical',
    roles: ['CHECK', 'LAB', 'TREAT'],
    group: '门诊业务',
  },
  { key: 'pharmacy', label: '药房管理', icon: 'Pill', roles: ['PHARMACY'], group: '门诊业务' },
  { key: 'trace', label: '就诊追踪', icon: 'Activity', roles: [], group: '服务与管理' },
  {
    key: 'guide',
    label: '院内导览',
    icon: 'Map',
    roles: ['PATIENT', 'MANAGER', 'REG', 'DOCTOR', 'NURSE', 'CHECK', 'LAB', 'TREAT', 'PHARMACY'],
    group: '服务与管理',
  },
  { key: 'log', label: '操作记录', icon: 'History', roles: [], group: '服务与管理' },
]
export function visible(r: Role) {
  const items = nav.filter((n) =>
    r === 'ADMIN' ? !['patient', 'profile', 'records', 'inbox','cases'].includes(n.key) : n.roles.includes(r),
  )
  const first = ['LAB','TREAT','CHECK'].includes(r) ? 'tests' : r === 'PATIENT' ? 'patient' : r === 'DOCTOR' ? 'clinic' : r === 'REG' ? 'billing' : r === 'MANAGER' || r === 'ADMIN' ? 'operations' : ''
  return items.sort((a, b) => Number(b.key === first) - Number(a.key === first))
}

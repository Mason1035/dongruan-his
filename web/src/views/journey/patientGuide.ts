import type { Board, Visit, Item } from '../../types'
import { buildArrivalView } from '../arrival/arrival'
import { buildPatientTasks } from './tasks'

export const topics = [
  { id: 'booking', label: '预约挂号', questions: [
    '第一次看病要走哪些流程？', '明天呼吸内科还有号吗？', '怎样帮家人挂号？', '没有余号怎么候补？',
    '我想找看过的医生', '怎么改约时间？', '临时停诊怎么办？', '怎么退号？', '眼睛不舒服挂哪个科？',
  ] },
  { id: 'waiting', label: '报到候诊', questions: [
    '挂号后怎么报到？', '迟到了还能报到吗？', '前方 0 人就能进去吗？', '叫到我后去哪？',
    '我过号了还要重新挂号吗？', '怎么看分诊记录？', '院内公告在哪？', '怎么找电梯？', '候补有号后保留多久？',
  ] },
  { id: 'payment', label: '门诊缴费', questions: [
    '医生开单了怎么交钱？', '多个项目能一起付吗？', '如何扫码模拟付款？', '钱付了没看到号怎么办？',
    '支付单过期怎么办？', '检查没做可以退款吗？', '一共花了多少钱？',
  ] },
  { id: 'tests', label: '检查检验', questions: [
    '交完费去哪做检查？', '标本条码出来后做什么？', '已经抽血还要再缴费吗？', '检查待审核是什么意思？',
    '怎么改约检查时间？', '标本退回要重新采集吗？', '处置签到就完成了吗？', '检查报告复核退回怎么办？',
  ] },
  { id: 'reports', label: '报告回诊', questions: [
    '在哪里看检查报告？', '报告只出了一份怎么办？', '同一天两张化验单怎么区分？',
    '报告出齐后要重新挂号吗？', '怎么打印报告？', '已结诊怎么复诊？',
    '错过回诊号了', '健康时间轴在哪？', '怎么提交随访反馈？', '评价本次就诊',
  ] },
  { id: 'pharmacy', label: '处方取药', questions: [
    '医生开了处方后怎么办？', '药费怎么交？', '取药带什么？', '审方驳回了怎么办？',
    '显示已发药但我没拿到药怎么办？', '怎么退药？', '怎么查看电子处方？', '什么是待调配？', '已重开为处方是什么意思？',
  ] },
] as const
export type Topic = typeof topics[number]['id']
export const links = {
  booking: '查看可约号源', home: '回首页看凭证', payment: '查看待缴项目', reports: '打开查报告',
  pharmacy: '查看处方', records: '打开就诊档案', inbox: '查看消息', profile: '管理就诊人',
  health: '打开健康时间轴', map: '打开院内导览', dispensary: '定位门诊药房',
} as const
export type PatientLink = keyof typeof links

// Fixed internal destinations only. No URLs or actions are parsed from a model response.
const bySource = new Map<string, PatientLink>()
function group(target: PatientLink, ...sources: string[]) {
  for (const title of sources) bySource.set(title, target)
}
group('booking', '第一次来门诊', '选医生和分时号', '挂号与预约', '没号时怎样候补')
group('profile', '家人代办', '为家人切卡和撤销授权', '密码与家庭授权', '患者端登录', '建卡与找回账号')
group('inbox', '候补有号后的操作', '候补排队')
group('home', '到院报到', '候诊与叫号', '改约时间', '临时停诊', '取消挂号', '到院报到的时段',
  '错过报到时间', '排在队首还要等吗', '叫到我后去哪里', '错过叫号后的重排', '确认挂号是否成功',
  '改约补差与退差', '医生停诊后转约', '医生接诊后看哪里', '检查和检验分开办理',
  '结果齐了怎样回诊', '在手机上找到下一步', '检验条码与采样', '是否需要再次挂号', '断网时怎样核对进度')
group('records', '核对本次实付', '付款结果不确定', '支付失败与重新选单', '退费与退药',
  '退号后核对退款', '合并单与退款核对', '退药与原单退款', '已付款项目如何退费',
  '就诊资料与费用凭据', '结诊与再次就诊', '药品暂时无法结算', '检查前是否需要准备')
group('payment', '缴费与收款', '合并付款的范围', '医生开单后缴费', '医生开处方以后', '模拟收银台付款')
group('reports', '报告与医技', '查找部分出齐的报告', '查到已发布报告', '同名报告如何区分',
  '报告不全时先做什么', '检查报告被退回复核', '找不到历史报告', '检查登记与影像复核',
  '已采样还没出结果', '处置签到与完成')
group('pharmacy', '药师驳回了处方', '发药后核对品种和数量', '在哪里查看电子处方')
group('dispensary', '药房取药', '药费已付去哪里领取')
group('home', '找常看的医生')
group('records', '用完门诊服务如何评价', '分诊与测量记录')
group('home', '回诊号与普通候诊号', '标本退回和重新采集', '检查时间预约和改约')
group('health', '并排查看历史检验值')
group('inbox', '查看随访和回复', '查看院内公告')
group('pharmacy', '药房处理进度', '驳回后的新旧处方')
group('map', '看不清字和院内找路', '就诊导航')
export const guideLink = (source?: string) => source ? bySource.get(source) : undefined

export function openVisits(visits: readonly Visit[], orders: readonly Item[], patientId?: number | null) {
  if (patientId == null) return []
  const pending = new Set(orders.filter(o => o.orderState === 'UNPAID' || o.orderState === 'PAID').map(o => o.registerId))
  function priority(v: Visit) {
    if (v.visitState === 'CALLED' || v.returnLine?.state==='CALLED') return 0
    if (v.arrivalStatus === 'SUSPENDED') return 1
    if (v.arrivalStatus === 'OPEN' || v.arrivalStatus === 'LATE') return 2
    if (v.visitState === 'IN_VISIT' && pending.has(v.id)) return 3
    if (v.visitState === 'WAITING') return 4
    if (v.visitState === 'IN_VISIT') return 5
    return 6
  }
  return visits.filter(v => v.patientId === patientId && ['CALLED', 'IN_VISIT', 'WAITING', 'BOOKED'].includes(v.visitState))
    .sort((a,b) => priority(a) - priority(b) || a.visitDay.localeCompare(b.visitDay) ||
      (a.slotCode || '').localeCompare(b.slotCode || ''))
}

export interface Suggestion {
  topic: Topic
  title: string
  detail: string
  target: PatientLink | null
  urgent?: boolean
}

// This is evaluated only in the current browser. Neither the board nor the result becomes a model prompt.
export function nextStep(board: Board | undefined, selectedId: number | undefined, offline: boolean): Suggestion | null {
  const id = board?.actor.patientId
  if (!board || id == null || board.actor.role !== 'PATIENT' || (board.profile && board.profile.id !== id)) return null
  if (offline) return { topic: 'waiting', title: '就诊进度待同步', detail: '联网更新前，请以现场叫号为准。', target: null }
  const visits = openVisits(board.visits, board.orders, id)
  const v = selectedId == null ? visits[0] : visits.find(row => row.id === selectedId)
  if (!v && selectedId != null) return null
  if (!v) {
    const offer = board.waitlist?.some(t => t.state === 'OFFERED')
    if (offer || board.waitlist?.some(t => t.state === 'WAITING')) return {
      topic: 'booking', title: offer ? '请核对候补通知' : '正在候补', target: 'inbox',
      detail: offer ? '请在消息里核对保留时间和付款结果。' : '收到名额通知后才需要付款。', urgent: offer,
    }
    const last = board.visits.filter(row => row.patientId === id)
      .sort((a,b) => b.visitDay.localeCompare(a.visitDay) || b.updatedAt.localeCompare(a.updatedAt))[0]
    if (last) {
      if (last.visitState === 'FINISHED') return {
        topic: 'reports', title: '本次已结诊', target: 'records',
        detail: '可在就诊档案查看历史报告、处方和支付记录。',
      }
      const status = buildArrivalView({ visit: last, activePatientId: id })
      return { topic: 'booking', title: status.headline, detail: status.nextStep, target: 'records' }
    }
    return { topic: 'booking', title: '先选科室和医生', detail: '可预约今天起 7 天内的号，模拟付款后才占号。', target: 'booking' }
  }
  const doctor = board.doctors.find(d => d.id === v.doctorId) ?? board.pastDoctors?.find(d => d.id === v.doctorId)
  const items = board.orders.filter(o => o.registerId === v.id)
  if (v.visitState !== 'IN_VISIT' || !items.length) {
    const arrival = buildArrivalView({ visit: v, doctor, activePatientId: id })
    return {
      topic: arrival.stage === 'SUSPENDED' ? 'booking' : 'waiting',
      title: arrival.headline, detail: arrival.nextStep || '有新开的项目时，请在首页核对。',
      target: 'home', urgent: arrival.urgent,
    }
  }
  if (v.returnLine && v.returnLine.state!=='SEEN') return {
    topic:'waiting', title:v.returnLine.state==='CALLED'?'回诊已叫到您':'正在等待回诊',
    detail:'回诊号 A'+String(v.returnLine.number).padStart(3,'0')+' · '+(doctor?.room||'请向分诊台核对诊室')+'，无需重复挂号。',
    target:'home', urgent:v.returnLine.state==='CALLED',
  }
  const tasks = buildPatientTasks(v,items,doctor,board.services)
  const rejected = tasks.action.some(t => t.tag === 'RX_REJECTED')
  if (rejected) {
    const other = tasks.action.some(t => t.tag === 'RX_READY' || t.tag === 'UNPAID')
    return {
      topic: 'pharmacy', title: other ? '有多项处方，请分开核对' : '处方被驳回，请先核对原因',
      detail: other ? '驳回项已退款，勿再次支付。请分别核对其余项目的缴费和发药状态。' : '驳回项已退款，带凭证回原诊室联系医生。',
      target: 'pharmacy', urgent: true,
    }
  }
  if (tasks.unpaidCount) return { topic: 'payment', title: tasks.headline, detail: tasks.subtitle, target: 'payment' }
  if (tasks.readyToReturn) return { topic: 'reports', title: '请回原诊室，无需重新挂号', detail: tasks.action[0]!.location, target: 'reports' }
  if (tasks.action.length && tasks.action.every(t => t.tag === 'RX_READY')) return {
    topic: 'pharmacy', title: tasks.headline, detail: tasks.subtitle, target: 'dispensary',
  }
  if (tasks.action.length) return {
    topic: 'tests', title: tasks.partialReports || tasks.action.length > 1 ? tasks.headline : tasks.action[0]!.badge,
    detail: tasks.action.length > 1 ? '按首页清单核对各项地点，分开办理。' : tasks.action[0]!.detail, target: 'home',
  }
  if (tasks.waiting.length && tasks.waiting.every(t => t.tag === 'RX_PROCESSING')) return {
    topic: 'pharmacy', title: tasks.headline, detail: tasks.subtitle, target: 'pharmacy',
  }
  if (tasks.waiting.length) return {
    topic: 'reports', title: tasks.headline,
    detail: tasks.partialReports ? tasks.subtitle : tasks.waiting[0]!.detail, target: 'reports',
  }
  if (tasks.done.some(t => t.tag === 'RX_DONE' || t.tag === 'RETURNED')) return {
    topic: 'pharmacy', title: '药房操作已完成', target: 'pharmacy',
    detail: '请核对发药或退药记录，无需重复领取。结诊安排请向原诊室确认。',
  }
  return { topic: 'reports', title: '当前没有待办项目', detail: '请核对本次记录，后续安排请向原诊室确认。', target: 'records' }
}

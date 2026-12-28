import type { Item, Kind } from './types'

export const stageLabels = {
  CHECKED_IN: '检查已签到',
  EXAM_CALLED: '已叫号 · 请前往检查室',
  RECEIVED: '检验科已签收',
  RECOLLECT: '请到检验区重新采集',
  SCHEDULED: '检查已预约',
  REVIEW: '检查报告待审核',
  REWORK: '检查报告待修改',
  BARCODED: '待采样',
  COLLECTED: '已采样 · 待检验',
  SIGNED_IN: '处置已签到',
  RECORDED: '处置待确认',
  COMPLETED: '执行完成',
  CANCELLED: '已退费 · 流程取消',
}
export type Stage = keyof typeof stageLabels

// Quick completion has no workflow row. A staged order must also reach COMPLETED.
export function hasPublishedReport(item: Item): boolean {
  return item.kind !== 'RX' && item.orderState === 'DONE' && !!item.report?.trim()
    && (!item.progress || item.progress.stage === 'COMPLETED')
}

export function techComplete(item: Item): boolean {
  return hasPublishedReport(item) || (item.kind === 'TREAT' && item.orderState === 'DONE'
    && (!item.progress || item.progress.stage === 'COMPLETED'))
}
export const images = {
  RINGS: '同心圆模体',
  GRID: '网格模体',
  WEDGE: '阶梯模体',
}
export type ImageCode = keyof typeof images
export interface ClinicalProgress {
  deviceCode?:string|null; deviceName?:string|null; roomName?:string|null
  briefing?:string|null; endsAt?:string|null; checkedAt?:string|null; calledAt?:string|null
  stage: Stage
  revision: number
  appointmentAt: string | null
  barcode: string | null
  sampleType: string | null
  imageCode: ImageCode | null
  reviewer: string | null
  startedAt: string
  recordedAt: string | null
  updatedAt: string
  refundable: boolean
}
export interface Task extends Omit<ClinicalProgress, 'stage' | 'refundable'> {
  stage: Stage | 'READY'
  orderId: number
  startedBy: string
  recordedBy: string | null
  authorAccount: string | null
  draftText: string | null
  returnReason: string | null
}
export interface NoteDraft {
  details?:import('./types').ChartFields|null
  revision: number
  baseRevision: number
  complaint: string | null
  history: string | null
  allergy: string | null
  diagnosis: string | null
  advice: string | null
  updatedAt: string
}
export interface RxLine {
  itemId: number
  quantity: number
  instruction: string
  usage: { route: string; dose: string; frequency: string; days: number | undefined }
}
export interface RxGroup {
  id?: number
  title: string
  revision: number
  lines: RxLine[]
}

const opening: Record<Kind, string> = {
  CHECK: '预约检查', LAB: '标本条码', TREAT: '处置签到', RX: '',
}
const nextAction: Record<Stage, string> = {
  SCHEDULED: '检查登记',
  CHECKED_IN: '检查叫号',
  EXAM_CALLED: '检查登记',
  RECEIVED: '填写检验报告',
  RECOLLECT: '重新采集',
  REVIEW: '报告审核',
  REWORK: '修改报告',
  BARCODED: '采样登记',
  COLLECTED: '填写检验报告',
  SIGNED_IN: '记录处置',
  RECORDED: '完成确认',
  COMPLETED: '',
  CANCELLED: '',
}
export const actionLabel = (o: Item) => o.progress ? nextAction[o.progress.stage] : opening[o.kind]
export const displayDate = (date?: string | null) => date?.replace('T', ' ').slice(0, 16) || '—'

export interface WorkflowCommand {
  action: 'schedule' | 'scheduleNow' | 'submit' | 'approve' | 'reject' | 'barcode' | 'collect'
    | 'examArrival' | 'examCall' | 'receive' | 'rejectSample'
    | 'labReport' | 'signIn' | 'record' | 'complete'
  device?:string; deviceRevision?:number
  appointmentAt?: string
  imageCode?: ImageCode
  sampleType?: string
  barcode?: string
  text?: string
  readings?: import('./types').Reading[]
}

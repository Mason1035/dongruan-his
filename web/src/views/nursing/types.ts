import type { Visit, ReturnLine } from '../../types'
export interface Vital {
  revision:number
  temperature:number|null
  systolic:number|null
  diastolic:number|null
  pulse:number|null
  oxygen:number|null
  destination:string
  concern:string
  author:string
  recordedAt:string
  acknowledgedBy:string|null
  acknowledgedAt:string|null
}
export interface NursingTask {
  id:number
  content:string
  state:'OPEN'|'DONE'|'CANCELLED'
  creator:string
  createdAt:string
  executor:string|null
  completedAt:string|null
  outcome:string|null
  revision:number
}
export interface NursingSummary { observations:Vital[]; tasks:NursingTask[] }
export interface DeskLine extends Pick<Visit,'id'|'patientId'|'gender'|'age'|'queueNo'|'doctorId'> {
  name:string
  day:string
  state:'WAITING'|'CALLED'|'IN_VISIT'
  queueRank:number
  skippedCount:number
  returnLine?:ReturnLine
  canReturn:boolean
  observation:Vital|null
  tasks:NursingTask[]
}
export function labelVitals(o:Vital) {
  const values = [o.temperature!=null ? o.temperature.toFixed(1)+' °C':'',
    o.systolic!=null ? o.systolic+'/'+o.diastolic+' mmHg':'',
    o.pulse!=null ? '脉搏 '+o.pulse+' 次/分':'', o.oxygen!=null ? '血氧 '+o.oxygen+'%':'']
  return values.filter(Boolean).join('　')||'本次仅核对分诊信息'
}
export const dateTime=(value:string)=>value.replace('T',' ').slice(5,16)
export const isReturning=(line?:ReturnLine)=>line?.state==='WAITING'||line?.state==='CALLED'

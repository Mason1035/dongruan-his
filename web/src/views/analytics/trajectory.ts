export interface Segment { samples: number; minutes: number | null }
export interface TrajectoryPoint {
  visits: number; arrived: number; noShows: number; cancelled: number; waiting: number; finished: number
  slotsUsed: number; capacity: number; requests: number; converted: number; offers: number; expired: number
  grossFen: number; refundFen: number; netFen: number; refundCount: number
  journey: Segment; waitTime: Segment; encounter: Segment; imaging: Segment; lab: Segment; pharmacy: Segment
}
export interface Reference { first: string; last: string; visits: number; netFen: number; settlements: number }
export interface TrajectoryReport {
  first: string; last: string; departmentId: number; generatedAt: string
  departments: { id: number; name: string }[]
  summary: TrajectoryPoint
  daily: { day: string; data: TrajectoryPoint }[]
  doctors: { doctorId: number; name: string; departmentId: number; department: string; data: TrajectoryPoint }[]
  channels: { name: string; grossFen: number; refundFen: number; refundCount: number }[]
  previous: Reference; lastYear: Reference
}

export const segmentNames = [
  ['journey', '就诊全程', '报到至结诊'],
  ['waitTime', '候诊', '报到至接诊'],
  ['encounter', '诊疗', '接诊至结诊'],
  ['imaging', '检查', '付款至完成'],
  ['lab', '检验', '付款至完成'],
  ['pharmacy', '取药', '付款至发药'],
] as const

export function previousDay(day: string, offset: number) {
  const value = new Date(day + 'T00:00:00Z')
  if (!Number.isFinite(value.getTime())) return ''
  value.setUTCDate(value.getUTCDate() - offset)
  return value.toISOString().slice(0, 10)
}

export function intervalError(first: string, last: string) {
  if (!first || !last) return '请填写开始和结束日期。'
  if (first > last) return '结束日期不能早于开始日期。'
  if (first < previousDay(last, 30)) return '一次最多查看 31 天，请缩短区间。'
  return ''
}

export function comparison(current: number, base: number) {
  if (!Number.isFinite(current) || !Number.isFinite(base) || base <= 0) return '—'
  const pct = (current - base) * 100 / base
  return (pct > 0 ? '+' : '') + pct.toFixed(1) + '%'
}

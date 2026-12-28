/**
 * 运营大屏纯函数格式化工具。
 * 严格约束：所有金额按「整数分」传入，所有时长按「分钟」传入。
 */

export { formatFen } from '../../amount'

export function formatCount(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '—'
  return Math.round(value).toLocaleString('zh-CN')
}

export function safeRate(numerator: number, denominator: number): number | null {
  if (!Number.isFinite(numerator) || !Number.isFinite(denominator) || denominator <= 0) return null
  return (numerator / denominator) * 100
}

export function formatRate(numerator: number, denominator: number, digits = 1): string {
  const r = safeRate(numerator, denominator)
  if (r === null) return '—'
  return `${r.toFixed(digits)}%`
}

export function formatMinutes(minutes: number | null | undefined, sampleCount?: number): string {
  if (sampleCount !== undefined && sampleCount <= 0) return '—'
  if (minutes === null || minutes === undefined || !Number.isFinite(minutes) || minutes < 0) return '—'
  return `${minutes.toFixed(1)} 分钟`
}

export function formatDelta(pct: number | null | undefined): string {
  if (pct === null || pct === undefined || !Number.isFinite(pct)) return '无可比基准'
  const sign = pct > 0 ? '+' : ''
  return `${sign}${pct.toFixed(1)}% 较上期`
}

export function shortDay(day: string): string {
  if (/^\d{4}-\d{2}-\d{2}$/.test(day)) {
    return `${Number(day.slice(5, 7))}/${Number(day.slice(8, 10))}`
  }
  return day
}

export function formatDateTime(value: string): string {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}

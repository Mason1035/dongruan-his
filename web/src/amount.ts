// 金额以分传入，负号统一放在币种符号之前。
export function formatFen(fen: number | null | undefined, opts?: { showPlus?: boolean }): string {
  if (fen === null || fen === undefined || !Number.isFinite(fen)) return '—'
  const rounded = Math.round(fen)
  const sign = rounded < 0 ? '-' : opts?.showPlus && rounded > 0 ? '+' : ''
  const absYuan = Math.abs(rounded) / 100
  return `${sign}¥${absYuan.toLocaleString('zh-CN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`
}

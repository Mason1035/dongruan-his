// One shared origin per series. A day with no observations is a gap, not a zero.
export function trendScale(points: (number | null)[], secondary: number[], integral: boolean) {
  const series = [...points, ...secondary].filter((v): v is number => v != null && Number.isFinite(v))
  const lo = Math.min(0, ...series)
  const hi = Math.max(0, ...series)
  const rough = (hi - lo || 4) / 4
  const unit = 10 ** Math.floor(Math.log10(rough))
  const multiple = [1, 2, 2.5, 5, 10].find(n => n * unit >= rough) || 10
  const step = integral ? Math.max(1, Math.ceil(multiple * unit)) : Math.max(0.01, multiple * unit)
  const min = Math.floor(lo / step)
  const max = Math.max(min + 1, Math.ceil(hi / step) || (min === 0 ? 4 : 0))
  const ticks = Array.from({length:max - min + 1}, (_, i) => Number(((min + i) * step).toFixed(3)))
  const segments: { start: number; values: number[] }[] = []
  points.forEach((v, index) => {
    if (v === null || !Number.isFinite(v)) return
    const last = segments.at(-1)
    if (last && index === last.start + last.values.length) last.values.push(v)
    else segments.push({start: index, values: [v]})
  })
  return {ticks, segments, fraction: (v: number) => (v / step - min) / (max - min)}
}

// A negative net is drawn to the left of the same zero line as a positive net.
export function bars(values: Array<number | null>) {
  const finite = values.filter((n): n is number => n != null && Number.isFinite(n))
  const lo = Math.min(0, ...finite)
  const hi = Math.max(0, ...finite)
  const range = (hi - lo) || 1
  const zero = -100 * lo / range
  return {
    zero,
    x: (amount: number | null) => zero + 100 * Math.min(0, amount || 0) / range,
    width: (amount: number | null) => Math.abs(amount || 0) * 100 / range,
  }
}

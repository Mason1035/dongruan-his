import type { Receipt } from './types'

function amountGroup() {
  return { count: 0, cash: 0, total: 0 }
}

// Preview only. Server rechecks operator, scope and ledger snapshot on save.
export function breakdown(receipts: readonly Receipt[], operator: string) {
  const suffix = ' · ' + operator
  const mine: Receipt[] = []
  const original: Receipt[] = []
  const byOthers = amountGroup(), forOthers = amountGroup(), unknown = amountGroup()
  let missingCount = 0
  for (const r of receipts) {
    const handled = r.actor.endsWith(suffix)
    const refund = r.amount < 0
    const origin = refund ? r.sourceActor : r.actor
    const owned = !!origin?.endsWith(suffix)
    if (handled) mine.push(r)
    if (owned) original.push(r)
    if (!refund) continue
    if (!origin?.trim()) missingCount++
    if (handled === owned) continue
    const group = !origin?.trim() ? unknown : handled ? forOthers : byOthers
    group.count++
    group.total -= r.amount
    if (r.payChannel === 'CASH') group.cash -= r.amount
  }
  return { mine, original, byOthers, forOthers, unknown, missingCount }
}

import type { Choice } from './appointments'

export type GuestSlot = Pick<Choice, 'day' | 'doctorId' | 'slot'>
type Stage = 'picker' | 'login'
type Saved = GuestSlot & { stage: Stage; expires: number }
const key = 'dr-guest-appointment'
const ttl = 15 * 60 * 1000

// Only a public slot is kept in this tab. Never cache card details, a name or a recovery code.
export function saveGuestSlot(value?: GuestSlot, stage: Stage = 'login') {
  try {
    if (!value) sessionStorage.removeItem(key)
    else {
      const { day, doctorId, slot } = value
      sessionStorage.setItem(key, JSON.stringify({ day, doctorId, slot, stage, expires: Date.now() + ttl }))
    }
  } catch {
    // Storage restrictions should not interrupt registration.
  }
}

export function readGuestSlot(): Saved | undefined {
  try {
    const item = sessionStorage.getItem(key)
    if (!item) return
    const value = JSON.parse(item)
    if (
      Number.isSafeInteger(value?.doctorId) &&
      value.doctorId > 0 &&
      typeof value.day === 'string' &&
      /^\d{4}-\d{2}-\d{2}$/.test(value.day) &&
      typeof value.slot === 'string' &&
      /^(WALK_IN|\d{2}:\d{2})$/.test(value.slot) &&
      ['picker', 'login'].includes(value.stage) &&
      Number.isSafeInteger(value.expires) &&
      value.expires > Date.now() &&
      value.expires <= Date.now() + ttl
    )
      return value
  } catch {
    // Drop corrupted or inaccessible selections.
  }
  saveGuestSlot()
}

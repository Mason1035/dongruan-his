export type Channel = 'WECHAT' | 'ALIPAY' | 'CASH'
export type PayState = 'PENDING' | 'SUCCESS' | 'CANCELLED' | 'FAILED' | 'EXPIRED'
export type Decision = 'SUCCESS' | 'FAILED'

export interface Registration {
  waitId?: number
  slot?: string
  expectedFee?: number
  expectedDoctor?: string
  expectedDepartment?: string
  cardId?: number
  doctorId: number
  day: string
  realName: string
  idNumber?: string
  age: number
  gender: string
}
export interface Intent {
  label: string
  amount: number
  registration?: Registration
  exchange?: { doctorId: number; day: string; slot: string; expectedFee: number; revision: number }
  registerId?: number
  orderId?: number
  choices?: import('./types').Item[]
  resume?: string
}
export interface Trade {
  bundleNo?: string | null
  tradeNo: string
  registerId: number
  orderId: number
  amount: number
  method: string
  actor: string
  payChannel: Channel | 'LEGACY'
  payState: PayState
  gatewayNo?: string | null
  originalNo?: string | null
  label: string
  reason?: string | null
  issuedAt: string
  expiresAt?: string | null
  createdAt: string
}
export interface Checkout {
  trade: Trade
  remainingSeconds: number
  bookingTime?: { day: string; slot: string } | null
  scanKey?: string | null
}
export interface Wallet {
  suffix: string
  channel: Channel
  amount: number
  state: PayState
  remainingSeconds: number
}
export const channels = { WECHAT: '微信支付', ALIPAY: '支付宝', CASH: '窗口现金', LEGACY: '历史收款' }
export const states = {
  PENDING: '等待付款',
  SUCCESS: '支付成功',
  CANCELLED: '已取消',
  FAILED: '支付失败',
  EXPIRED: '已超时',
}
export const channelIcon = {
  WECHAT: 'MessageCircle',
  ALIPAY: 'WalletCards',
  CASH: 'Banknote',
  LEGACY: 'CreditCard',
}
export const countdown = (seconds: number) =>
  [Math.floor(seconds / 60), seconds % 60].map((v) => String(v).padStart(2, '0')).join(':')
export const pendingKey = 'dr-checkout-' + location.pathname
export const stamp = (s?: string | null) => s?.replace('T', ' ').slice(0, 19) || '—'

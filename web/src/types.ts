export type Role = 'MANAGER' | 'ADMIN' | 'REG' | 'NURSE' | 'DOCTOR' | 'CHECK' | 'LAB' | 'TREAT' | 'PHARMACY' | 'PATIENT'
export interface Actor {
  account: string
  unit: string
  doctorId: number | null
  ownerId: number | null
  role: Role
  name: string
  patientId: number | null
}
export interface Patient {
  id: number
  realName: string
  gender: string
  age: number
}
export type ReturnLine = { state:'WAITING'|'CALLED'|'SEEN'; number:number; revision:number; position:number; calledAt?:string }
export interface Visit extends Omit<Patient, 'id'> {
  returnLine?:ReturnLine
  canReturn?:boolean
  id: number
  patientId: number
  doctorId: number
  queueNo: number
  visitDay: string
  slotCode: string | null
  checkedInAt: string | null
  estimatedMinutes?: number | null
  sampleIntervals?: number | null
  ahead: number | null
  queueRank: number
  skippedCount: number
  registrationFee: number
  bookingRevision: number
  channelName: string | null
  substituteId?: number | null
  arrivalStatus: 'SUSPENDED' | 'FUTURE' | 'EXPIRED' | 'EARLY' | 'OPEN' | 'LATE' | null
  visitState: 'BOOKED' | 'NO_SHOW' | 'EXPIRED' | 'WAITING' | 'CALLED' | 'IN_VISIT' | 'CANCELLED' | 'FINISHED'
  arrivedAt: string
  calledAt: string | null
  startedAt: string | null
  endedAt: string | null
  updatedAt: string
}
export interface Doctor {
  id: number
  name: string
  department: string
  title: string
  room: string
  fee: number
  quota: number
  booked: number
  remaining: number
  morningQuota: number | null
  morningBooked: number
  scheduleRevision: number
  temporaryClosure?: boolean
  closureRevision?: number
  substituteId?: number | null
  reserved?: number
}
export type Kind = 'RX' | 'LAB' | 'TREAT' | 'CHECK'
export interface Reading {
  name: string
  value: string
  unit: string
  low: string
  high: string
  flag?: 'LOW' | 'HIGH' | 'NORMAL'
}
export interface ClinicalDocument {
  usage?: { route: string; dose: string; frequency: string; days: number } | null
  readings: Reading[]
  author: string | null
  decision: 'REJECTED' | 'RETURNED' | null
  reviewedBy: string | null
  reason: string | null
}
export interface Item {
  rxStage?: keyof typeof import('./views/rx/stages').rxLabels | null
  replacesId?: number | null
  replacedById?: number | null
  resolution?: string | null
  progress?: import('./clinical').ClinicalProgress | null
  refundable?: boolean
  document?: ClinicalDocument | null
  id: number
  registerId: number
  kind: Kind
  itemId: number
  itemName: string
  quantity: number
  unitPrice: number
  orderState: 'UNPAID' | 'PAID' | 'DONE' | 'REFUNDED' | 'VOID' | 'RETURNED'
  report: string | null
  instruction: string
  createdAt: string
  updatedAt: string
}
export interface ServiceItem {
  id: number
  name: string
  kind: Kind
  price: number
  destination: string
}
export interface Entry {
  id: number
  registerId: number | null
  actor: string
  activity: string
  createdAt: string
}
export interface Drug {
  id: number
  code: string
  name: string
  spec: string
  unit: string
  manufacturer?: string | null
  mnemonicCode?: string | null
  drugType?: string | null
  drugDosage?: string | null
  /** 元。旧接口兼容字段，计价统一使用 priceFen。 */
  price: number
  priceFen: number
  quantity: number
  reservedQty: number
  expiredQty: number
  batchCount: number
  thresholdQty: number
  expirationDate: string
}
export function usableStock(drug: Drug) {
  return Math.max(0, drug.quantity - drug.expiredQty - drug.reservedQty)
}
export interface DrugBatch {
  id: number
  drugId: number
  code: string
  expiresOn: string
  quantity: number
}
export interface Movement {
  batches: { movementId: number; code: string; expiry: string; delta: number }[]
  id: number
  drugId: number
  orderId: number | null
  delta: number
  reason: string
  actor: string
  createdAt: string
}
export interface Day {
  visitDay: string
  visits: number
  completed: number
  waiting: number
}
export interface Tally {
  payDay: string
  total: number
}
export interface Call {
  queueNo: number
  visitState: string
  department: string
  room: string
  calledAt: string | null
}
export interface Receipt {
  sourceActor?: string | null
  bundleNo?: string | null
  realName: string
  itemName: string
  tradeNo?: string | null
  payChannel: import('./payments').Channel | 'LEGACY'
  gatewayNo?: string | null
  originalNo?: string | null
  id: number
  registerId: number
  orderId: number
  amount: number
  method: string
  actor: string
  createdAt: string
}
export interface ChartFields {
  pastHistory:string; personalHistory:string; familyHistory:string; exam:string
  auxiliary:string; preliminary:string; diagnosisCode:string
}
export interface Note {
  details?: ChartFields | null
  complaint: string
  history: string
  allergy: string
  diagnosis: string
  advice: string
  revision: number
  updatedAt?: string
  confirmedAt?: string | null
}
export interface Intake {
  complaint: string
  history: string
  allergy: string
  shareHistory: boolean
  source: 'PATIENT' | 'FAMILY' | 'SAMPLE'
  revision: number
  updatedAt: string
}
export interface PreviousVisit {
  history: string
  allergy: string
  reportedComplaint?: string
  intakeSource?: Intake['source']
  id: number
  visitDay: string
  department: string
  doctor: string
  complaint: string
  diagnosis: string
  advice: string
}
export type SharedSummary = Pick<PreviousVisit, 'visitDay' | 'department' | 'doctor' | 'complaint' | 'diagnosis'>
export interface Detail {
  amendments?:Array<{orderId:number;version:number;text:string;publishedAt:string}>
  nursing?:import('./views/nursing/types').NursingSummary
  intake?: Intake | null
  previous?: PreviousVisit[]
  sharedHistory?: SharedSummary[]
  draft?: import('./clinical').NoteDraft
  visit: Visit
  note: Note | null
  orders: Item[]
  events: Entry[]
  receipts: Receipt[]
}
export interface Tracking {
  visit: Pick<Visit, 'doctorId' | 'queueNo' | 'visitDay' | 'visitState' | 'slotCode'>
  note: Pick<Note, 'revision' | 'confirmedAt'> | null
  orders: Pick<Item, 'kind' | 'orderState' | 'rxStage'>[]
  receipts: (Pick<Receipt, 'payChannel' | 'amount' | 'createdAt'> & { kind: Kind | 'REG' | 'OTHER' })[]
  received: number
  refunded: number
  pending: number
  capturedAt: string
}
export interface Bulletin {
  id:number; heading:string; body:string; audience:Role|'ALL'; publishedAt:string; endAt:string
  withdrawnAt:string|null; read:boolean; receipts:number
}
export interface Ticket {
  visit: Visit
  code: string
}
export interface WaitTicket {
  id: number
  day: string
  doctorId: number
  slot: string
  state: 'WAITING' | 'OFFERED' | 'EXPIRED' | 'STOPPED'
  ahead: number
  expiresAt: string | null
  remainingSeconds: number
}
export interface Board {
  parameters?:{HOLD_MINUTES:number;BUSY_QUEUE:number}
  restricted?:string[]
  restrictedLabels?:string[]
  bulletins?:Bulletin[]
  nurseTodos?:{id:number;name:string;queueNo:number;task:string}[]
  alertCount?:number
  preferences?: {patientId:number;doctorId:number;selected:boolean;revision:number}[]
  bios?: {doctorId:number;description:string;revision:number}[]
  ratedVisits?:number[]
  waitlist?: WaitTicket[]
  actor: Actor
  today: string
  day: string
  doctors: Doctor[]
  pastDoctors?: Doctor[]
  services: ServiceItem[]
  visits: Visit[]
  orders: Item[]
  carryVisits?: Visit[]
  carryOrders?: Item[]
  drugs?: Drug[]
  messages: Entry[]
  settings: { notice?: string; hotline?: string }
  read: number
  events?: Entry[]
  trend?: Day[]
  revenue?: Tally[]
  calls?: Call[]
  profile?: Patient
}
export interface Hello {
  phoneRecovery: boolean
  sampleEnrollment?: boolean
  demo: boolean
  sample: boolean
  today: string
  ai: boolean
}

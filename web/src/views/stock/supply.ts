import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { api } from '../../api'
import type { DrugBatch } from '../../types'

export interface Supplier {
  id: number
  code: string
  name: string
  contact: string
  phone: string
  enabled: boolean
  revision: number
  updatedBy: string
  updatedAt: string
}

interface Product {
  drugId: number
  code: string
  name: string
  spec: string
  unit: string
  batchCode: string
  expiresOn: string
}
export interface Line extends Product {
  lineNo: number
  quantity: number
  unitCostFen: number
  movementId: number | null
}
export const states = { PENDING: '待处理', RECEIVED: '已入库', CANCELLED: '已作废' }
export function purchaseState(p: Purchase) {
  if (p.approvalDecision === 'DECLINED') return '已驳回'
  if (p.state !== 'PENDING') return states[p.state]
  return p.approvalDecision === 'APPROVED' ? '待验收' : '待审批'
}
export interface Purchase {
  approvalDecision: 'APPROVED' | 'DECLINED' | null
  approvalReason: string | null
  approvedBy: string | null
  approvedAt: string | null
  id: number
  supplierId: number
  supplierName: string
  supplierCode: string
  deliveryNo: string
  state: keyof typeof states
  remark: string
  createdBy: string
  createdAt: string
  finishedBy: string | null
  finishedAt: string | null
  cancelReason: string | null
  totalFen: number
  lines: Line[]
}

export interface Batch extends DrugBatch {
  lastMovementId: number
}
export interface CountTarget {
  drugId: number
  batchId?: number
}
export interface Count extends Product, CountTarget {
  id: number
  bookQty: number
  countedQty: number
  delta: number
  reason: string
  actor: string
  createdAt: string
  movementId: number | null
}
export interface Alert extends Product {
  batchId: number
  quantity: number
  daysLeft: number
}

// Search and page on the server so a pending delivery remains findable after newer ones.
export function useStockPage<T>(endpoint: string, filters: () => Record<string, string>) {
  const q = ref(''),
    page = ref(1),
    total = ref(0),
    busy = ref(false),
    error = ref('')
  const rows = shallowRef<T[]>([])
  const size = 12
  const pages = computed(() => Math.max(1, Math.ceil(total.value / size)))
  const params = computed(() => new URLSearchParams({ q: q.value.trim(), ...filters() }).toString())
  let seq = 0,
    delay = 0,
    timer = 0

  async function refresh() {
    clearTimeout(delay)
    const n = ++seq
    busy.value = true
    try {
      const url = endpoint + '?' + params.value + '&page=' + page.value + '&size=' + size
      const data = await api<{ rows: T[]; total: number }>(url)
      if (n !== seq) return
      rows.value = data.rows
      total.value = data.total
      page.value = Math.min(page.value, pages.value)
      error.value = ''
    } catch (e) {
      if (n === seq) error.value = e instanceof Error ? e.message : '查询失败，请重新加载'
    } finally {
      if (n === seq) busy.value = false
    }
  }

  watch(
    params,
    () => {
      page.value = 1
    },
    { flush: 'sync' },
  )
  watch(
    [params, page],
    ([next], [last]) => {
      ++seq
      rows.value = []
      error.value = ''
      busy.value = true
      clearTimeout(delay)
      if (last && next !== last && q.value) delay = window.setTimeout(refresh, 220)
      else void refresh()
    },
    { immediate: true },
  )

  onMounted(() => {
    timer = window.setInterval(() => {
      if (!document.hidden && !busy.value) void refresh()
    }, 10000)
  })
  onBeforeUnmount(() => {
    seq++
    clearTimeout(delay)
    clearInterval(timer)
  })
  return { q, page, total, pages, busy, error, rows, refresh }
}

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../../api'
import { useHis } from '../../store'
import { usableStock } from '../../types'
import { requestKey } from '../../utils'
import type { Batch, CountTarget } from './supply'

const props = defineProps<{ target: CountTarget }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const h = useHis()
const drugId = ref(props.target.drugId)
const batchId = ref(props.target.batchId || 0)
const counted = ref<number | ''>('')
const reason = ref(''),
  key = requestKey()
const batches = ref<Batch[]>([])
const product = computed(() => h.drugs.find((d) => d.id === drugId.value))
const lot = computed(() => batches.value.find((b) => b.id === batchId.value))
const loading = ref(false),
  error = ref('')
let seq = 0
async function load() {
  const n = ++seq
  const desired = batchId.value
  batches.value = []
  counted.value = ''
  error.value = ''
  if (!drugId.value) return
  loading.value = true
  try {
    const result = await api<Batch[]>('/stock/' + drugId.value + '/batches')
    if (n !== seq) return
    batches.value = result
    batchId.value = result.some((b) => b.id === desired) ? desired : result.length === 1 ? result[0]!.id : 0
  } catch (e) {
    if (n === seq) error.value = (e as Error).message
  } finally {
    if (n === seq) loading.value = false
  }
}
watch(drugId, load, { immediate: true })
watch(batchId, () => {
  counted.value = ''
  reason.value = ''
})
const delta = computed(() =>
  !lot.value || counted.value === '' ? undefined : counted.value - lot.value.quantity,
)
const issue = computed(() => {
  const batch = lot.value,
    d = product.value,
    change = delta.value
  if (!batch || !d || change === undefined) return ''
  if (!Number.isInteger(counted.value) || Number(counted.value) < 0 || Number(counted.value) > 1000000)
    return '实盘数量须为 0 至 100 万的整数。'
  if (change > 0 && batch.expiresOn < h.today) return '已过期批次不可盘盈，只能登记账实相符或盘亏。'
  if (d.quantity + change > 1000000) return '该药品盘点后的实存总量不能超过 100 万。'
  if (batch.expiresOn >= h.today && change < -usableStock(d)) return '盘亏会占用已缴费待发药的预留库存。'
  return ''
})
async function save() {
  const batch = lot.value
  if (!batch || delta.value === undefined || issue.value || h.busy || !reason.value) return
  const ok = await h.act(
    '/stock/' + drugId.value + '/count',
    {
      batchId: batch.id,
      bookQty: batch.quantity,
      lastMovementId: batch.lastMovementId,
      countedQty: counted.value,
      reason: reason.value,
      requestKey: key,
    },
    delta.value ? '已登记盘点并更新库存' : '已登记盘点，账实相符',
  )
  if (ok) emit('saved')
}
</script>
<template>
  <ElDialog
    :model-value="true"
    :width="470"
    title="批次盘点"
    :close-on-click-modal="false"
    @close="emit('close')"
  >
    <form class="form" @submit.prevent="save">
      <label
        >盘点药品
        <select v-model.number="drugId" required aria-label="盘点药品">
          <option :value="0" disabled>请选择药品</option>
          <option v-for="d in h.drugs" :key="d.id" :value="d.id">
            {{ d.name }} · {{ d.spec }} · {{ d.code }} {{ d.manufacturer }}
          </option>
        </select>
      </label>
      <p v-if="loading" role="status">正在查询最新批次…</p>
      <p v-else-if="error" role="alert" class="warning">
        {{ error }} <button type="button" @click="load" class="link">重新加载</button>
      </p>
      <template v-else-if="product">
        <label
          >盘点批次
          <select v-model.number="batchId" required aria-label="盘点批次">
            <option :value="0" disabled>请选择批号</option>
            <option v-for="b in batches" :key="b.id" :value="b.id">
              {{ b.code }} · {{ b.expiresOn }} {{ b.expiresOn < h.today ? '（已过期）' : '' }}
            </option>
          </select>
        </label>
        <template v-if="lot">
          <div class="book">
            <span class="batch-id"
              >{{ lot.code }} · {{ lot.expiresOn < h.today ? '已过期' : '有效期至' }}
              {{ lot.expiresOn }}</span
            >
            <span
              >本批账面 <strong>{{ lot.quantity }} {{ product.unit }}</strong></span
            >
            <button type="button" class="link" @click="load">
              <I name="RefreshCw" :size="15" />重新加载
            </button>
          </div>
          <label
            >实盘数量（{{ product.unit }}）<input
              v-model.number="counted"
              type="number"
              min="0"
              max="1000000"
              required
              inputmode="numeric"
              placeholder="填写现场清点的实际数量"
              aria-label="实盘数量"
          /></label>
          <p v-if="issue" class="warning" role="alert">{{ issue }}</p>
          <p v-else-if="delta !== undefined" class="infobar" aria-live="polite">
            <b>{{
              delta === 0
                ? '账实相符'
                : (delta > 0 ? '盘盈 ' : '盘亏 ') + Math.abs(delta) + ' ' + product.unit
            }}</b>
            ·
            {{
              delta
                ? '调整后该药品总库存 ' + (product.quantity + delta) + ' ' + product.unit
                : '仅记录本次核对，库存不变'
            }}
          </p>
          <label
            >盘点说明<input
              v-model.trim="reason"
              maxlength="64"
              required
              placeholder="填写差异原因或核对结果"
          /></label>
          <p class="muted">
            该药品共预留 {{ product.reservedQty }}
            {{ product.unit }}。盘点期间若本批次有变动，须重新加载并清点。
          </p>
        </template>
      </template>
      <button class="primary" :disabled="h.busy || !lot || delta === undefined || !!issue || !reason">
        确认盘点
      </button>
    </form>
  </ElDialog>
</template>
<style scoped>
.form select {
  width: 100%;
  min-width: 0;
  text-overflow: ellipsis;
}
.book {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px;
  background: var(--paper);
  border-radius: 8px;
}
.batch-id {
  width: 100%;
  overflow-wrap: anywhere;
  font-size: 13px;
  color: var(--mid);
}
.book strong {
  margin-left: 8px;
  color: var(--ink);
  font-size: 18px;
  font-variant-numeric: tabular-nums;
}
.warning {
  margin: 0;
}
@media (max-width: 768px) {
  .form :is(input, select, button) {
    min-height: 44px;
  }
}
</style>

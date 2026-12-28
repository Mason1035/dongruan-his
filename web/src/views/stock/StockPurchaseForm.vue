<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../../api'
import { useHis } from '../../store'
import { money, requestKey } from '../../utils'
import type { Batch, Supplier } from './supply'

const props = defineProps<{ suppliers: Supplier[]; supplierId: number }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const h = useHis()
const supplierId = ref(props.supplierId),
  deliveryNo = ref(''),
  remark = ref('')
const key = requestKey()
const blank = () => ({
  key: requestKey(),
  drugId: 0,
  batchCode: '',
  expiresOn: '',
  fromBatch: false,
  quantity: 1,
  price: '',
})
type Draft = ReturnType<typeof blank>
const lines = ref([blank()])
const batches = ref<Record<number, Batch[]>>({})
const known = (line: Draft) =>
  batches.value[line.drugId]?.find((b) => b.code === line.batchCode.toUpperCase())
function syncExpiry(line: Draft) {
  const existing = known(line)
  if (existing || line.fromBatch) line.expiresOn = existing?.expiresOn || ''
  line.fromBatch = !!existing
}
async function choose(line: Draft) {
  line.batchCode = line.expiresOn = line.price = ''
  line.fromBatch = false
  const id = line.drugId
  if (!id || batches.value[id]) return
  try {
    batches.value[id] = await api<Batch[]>('/stock/' + id + '/batches')
    if (line.drugId === id) syncExpiry(line)
  } catch {
    // The server rechecks every batch at registration and again at receipt.
    batches.value[id] = []
  }
}
const amount = (line: Draft) => Number(line.quantity) * Math.round(Number(line.price) * 100)
const total = computed(() => lines.value.reduce((n, l) => n + amount(l), 0))
const active = computed(() => props.suppliers.some((s) => s.enabled && s.id === supplierId.value))
const issue = computed(() => {
  if (supplierId.value && !active.value) return '所选供应商已停用或无法读取，请重新选择。'
  const seen = new Set<string>()
  for (const [index, l] of lines.value.entries()) {
    const item = '第 ' + (index + 1) + ' 条明细'
    if (l.batchCode && !/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,31}$/.test(l.batchCode))
      return item + '的批号格式不正确。'
    if (l.drugId && l.batchCode) {
      const id = l.drugId + '/' + l.batchCode.toUpperCase()
      if (seen.has(id)) return item + '的药品和批号重复，请合并数量。'
      seen.add(id)
    }
    if (l.expiresOn && l.expiresOn < h.today) return item + '已过期，请核对批次。'
  }
  return ''
})
const ready = computed(
  () =>
    active.value &&
    deliveryNo.value &&
    !issue.value &&
    lines.value.every((l) => l.drugId && l.batchCode && l.expiresOn && l.quantity > 0 && Number(l.price) > 0),
)
async function save() {
  if (h.busy || !ready.value) return
  const ok = await h.act(
    '/stock/purchases',
    {
      supplierId: supplierId.value,
      deliveryNo: deliveryNo.value,
      remark: remark.value,
      requestKey: key,
      lines: lines.value.map((l) => ({
        drugId: l.drugId,
        batchCode: l.batchCode,
        expiresOn: l.expiresOn,
        quantity: l.quantity,
        unitCostFen: Math.round(Number(l.price) * 100),
      })),
    },
    '已创建采购单，验收后计入库存',
  )
  if (ok) emit('saved')
}
</script>
<template>
  <ElDialog
    :model-value="true"
    title="新建采购单"
    :width="710"
    :close-on-click-modal="false"
    @close="emit('close')"
  >
    <form class="form order-form-supply" @submit.prevent="save">
      <div class="pair">
        <label
          >供应商
          <select required v-model.number="supplierId" aria-label="采购供应商">
            <option disabled :value="0">请选择供应商</option>
            <option v-for="s in suppliers" :key="s.id" :value="s.id">{{ s.name }} · {{ s.code }}</option>
          </select>
        </label>
        <label
          >送货单号<input
            v-model.trim="deliveryNo"
            required
            maxlength="32"
            pattern="[A-Za-z0-9][A-Za-z0-9._\-]{0,31}"
            placeholder="同一供应商的单号不可重复"
        /></label>
      </div>
      <fieldset v-for="(l, i) in lines" :key="l.key">
        <legend>采购明细 {{ i + 1 }}</legend>
        <div class="line-grid">
          <label class="product"
            >采购药品
            <select required v-model.number="l.drugId" @change="choose(l)" aria-label="采购药品">
              <option disabled :value="0">请选择药品</option>
              <option v-for="d in h.drugs" :key="d.id" :value="d.id">
                {{ d.name }} · {{ d.spec }} / {{ d.unit }} · {{ d.code }} {{ d.manufacturer }}
              </option>
            </select>
          </label>
          <label class="batch"
            >批号
            <input
              required
              aria-label="批号"
              v-model.trim="l.batchCode"
              :disabled="!l.drugId"
              maxlength="32"
              :list="'lots-' + l.key"
              @input="syncExpiry(l)"
              placeholder="输入新批号或选择已有批次"
            />
          </label>
          <datalist :id="'lots-' + l.key">
            <option
              v-for="b in batches[l.drugId]"
              :key="b.id"
              :value="b.code"
              :disabled="b.expiresOn < h.today"
            >
              {{ b.expiresOn }}
            </option>
          </datalist>
          <label
            >有效期至<input
              v-model="l.expiresOn"
              required
              type="date"
              :min="h.today"
              max="9999-12-31"
              :disabled="!!known(l)"
          /></label>
          <label
            >采购数量<input
              v-model.number="l.quantity"
              required
              type="number"
              inputmode="numeric"
              min="1"
              max="1000000"
          /></label>
          <label
            >采购单价（元）<input
              v-model="l.price"
              required
              type="number"
              inputmode="decimal"
              min="0.01"
              max="9999.99"
              step="0.01"
              placeholder="0.00"
          /></label>
          <div class="subtotal">
            <span
              >小计 <b>{{ money(amount(l)) }}</b></span
            >
            <button v-if="lines.length > 1" type="button" class="link danger" @click="lines.splice(i, 1)">
              移除本行
            </button>
          </div>
        </div>
      </fieldset>
      <div class="foot">
        <button type="button" class="secondary" :disabled="lines.length >= 30" @click="lines.push(blank())">
          <I name="Plus" :size="15" />添加明细
        </button>
        <span
          >{{ lines.length }} 条明细 · 合计 <strong>{{ money(total) }}</strong></span
        >
      </div>
      <label
        >采购备注<input v-model.trim="remark" maxlength="96" placeholder="选填，如包装和到货情况"
      /></label>
      <p v-if="issue" class="warning" role="alert">{{ issue }}</p>
      <p v-else class="muted">创建后请核对实物并验收。确认验收前，采购数量不会计入库存。</p>
      <button class="primary" :disabled="h.busy || !ready">创建采购单</button>
    </form>
  </ElDialog>
</template>
<style scoped>
.pair,
.line-grid {
  display: grid;
  gap: 12px;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.order-form-supply fieldset {
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 12px 16px 16px;
}
.order-form-supply legend {
  margin: 0;
  padding: 0 6px;
  color: var(--teal-dark);
  font-weight: 600;
}
.line-grid {
  grid-template-columns: repeat(6, minmax(0, 1fr));
}
.line-grid > label {
  grid-column: span 2;
}
.line-grid > :is(.product, .batch) {
  grid-column: span 3;
}
.form :is(input, select) {
  min-width: 0;
  width: 100%;
  text-overflow: ellipsis;
}
.form input[type='date'] {
  font: inherit;
  min-height: 38px;
  padding: 8px 10px;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.form input[type='date']:focus-visible {
  outline: 2px solid var(--teal);
}
.subtotal,
.foot {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: space-between;
  font-variant-numeric: tabular-nums;
}
.subtotal {
  grid-column: 1/-1;
  color: var(--mid);
  font-size: 13px;
}
.subtotal b,
.foot strong {
  color: var(--ink);
}
.foot strong {
  font-size: 18px;
}
.warning {
  margin: 0;
}
@media (max-width: 600px) {
  .pair {
    grid-template-columns: 1fr;
  }
  .line-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .line-grid > label {
    grid-column: span 1;
  }
  .line-grid > :is(.product, .batch, label:has(input[type='date'])) {
    grid-column: 1/-1;
  }
  .order-form-supply fieldset {
    padding: 10px;
  }
  .form :is(button, input, select) {
    min-height: 44px;
  }
}
</style>

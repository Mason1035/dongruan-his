<script setup lang="ts">
import { drugMatches } from '../drugSearch'
import { usableStock } from '../types'
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { useHis } from '../store'
import { money, kinds, requestKey, confirm, problem } from '../utils'
import PresetChooser from './PresetChooser.vue'
import type { Preset } from '../templates'
import type { Kind, Item } from '../types'
import { unresolved, duplicate } from './rx/stages'
const PrescriptionGroups = defineAsyncComponent(() => import('./PrescriptionGroups.vue'))
const h = useHis(),
  p = defineProps<{ id: number; confirmed: boolean; noteRevision: number; orders: Item[]; allergy: string }>(),
  emit = defineEmits(['created'])
const kind = ref<Kind>(p.confirmed ? 'RX' : 'CHECK'),
  quantity = ref(1),
  instruction = ref(''),
  itemId = ref(0)
const query = ref('')
const availableDrugs = computed(() => h.drugs.filter(d => usableStock(d) > 0))
const selectedDrug = computed(() => kind.value === 'RX'
  ? availableDrugs.value.find(d => d.id === itemId.value) : undefined)
const options = computed(() =>
  kind.value === 'RX'
    ? availableDrugs.value
        .filter(d => drugMatches(d, query.value))
        .map((d) => ({
          id: d.id,
          name: d.name + ' · ' + d.spec + '（余 ' + usableStock(d) + ' ' + d.unit + '）' + (d.manufacturer || ''),
          price: d.priceFen,
        }))
    : h.board.services.filter((t) => t.kind === kind.value),
)
const chosen = computed(() => options.value.find((o) => o.id === itemId.value))
const available = computed(() => {
  return selectedDrug.value ? Math.min(20, usableStock(selectedDrug.value)) : 0
})
const rejected = computed(() => p.orders.filter(unresolved))
const originalId = ref<number>()
const original = computed(() => rejected.value.find(o => o.id === originalId.value))
const duplicates = computed(() => duplicate(p.orders, itemId.value))
const duplicateReviewed = ref(false)
const usage = ref({ route: '', dose: '', frequency: '', days: undefined as number | undefined })
const key = requestKey()
watch(
  kind,
  () => {
    itemId.value = kind.value === 'RX' ? 0 : options.value[0]?.id || 0
    quantity.value = 1
  },
  { immediate: true },
)
const templateTitle = ref('')
const reviewed = ref(false)
watch(
  [itemId, quantity, usage, instruction, originalId, () => p.noteRevision, () => p.allergy,
    () => duplicates.value.map(d => d.id + ':' + d.orderState).join('|'), () => chosen.value?.price],
  () => {
    reviewed.value = false
    duplicateReviewed.value = false
  },
  { deep: true },
)
async function applyRx(preset: Preset) {
  if (preset.kind !== 'RX' || !p.confirmed || h.busy) return
  const f = preset.fields
  if (
    (templateTitle.value ||
      instruction.value.trim() ||
      quantity.value !== 1 ||
      itemId.value !== 0) &&
    !(await confirm('模板会替换当前药品、数量、用法和备注，填入后仍需核对。', '替换处方草稿', '替换'))
  )
    return
  const drug = h.drugs.find((d) => d.id === f.drugId)
  if (!drug || usableStock(drug) < f.quantity) {
    problem(new Error('可用库存不足，未更改处方草稿。'))
    return
  }
  query.value = ''
  itemId.value = f.drugId
  quantity.value = f.quantity
  instruction.value = f.instruction
  usage.value = { ...f.usage }
  templateTitle.value = preset.title
  reviewed.value = false
}
// Filtering must never silently replace a drug, or apply an old dose to a new item.
function searchDrug() {
  if (itemId.value && !chosen.value) {
    itemId.value = 0
    quantity.value = 1
    usage.value = { route: '', dose: '', frequency: '', days: undefined }
    instruction.value = templateTitle.value = ''
  }
}
function selectDrug(event: Event) {
  const id = Number((event.target as HTMLSelectElement).value)
  if (kind.value === 'RX' && id !== itemId.value) {
    quantity.value = 1
    usage.value = { route: '', dose: '', frequency: '', days: undefined }
    instruction.value = ''
    templateTitle.value = ''
    reviewed.value = false
  }
  itemId.value = id
}
const needsReview = computed(() => p.confirmed && (!reviewed.value ||
  (!!duplicates.value.length && !duplicateReviewed.value) || (!!rejected.value.length && !original.value) ||
  !usage.value.dose || !usage.value.route || !usage.value.frequency || !usage.value.days))
async function submit() {
  if (!chosen.value || h.busy || needsReview.value) return
  let ok = await h.act(
    '/visits/' + p.id + '/orders',
    {
      kind: kind.value,
      itemId: itemId.value,
      quantity: quantity.value,
      instruction: instruction.value,
      ...(kind.value === 'RX' ? {
        usage: usage.value, reviewed: reviewed.value, duplicateReviewed: duplicateReviewed.value,
        noteRevision: p.noteRevision, replacesId: original.value?.id, expectedPriceFen:selectedDrug.value?.priceFen,
      } : {}),
      requestKey: key,
    },
    '已开立，等待缴费',
  )
  if (ok) emit('created')
}
</script>
<template>
  <PrescriptionGroups v-if="confirmed && !rejected.length" :id="id" :note-revision="noteRevision"
    :allergy="allergy" :orders="orders" @created="emit('created')" />
  <form class="form order-form" @submit.prevent="submit">
    <div v-if="confirmed" class="row">
      <I name="Pill" :size="18" /><b>开立处方</b><span class="muted">核对库存、规格和数量</span>
    </div>
    <div v-else class="switchbar">
      <button
        v-for="(title, k) in kinds"
        v-show="k !== 'RX'"
        :key="k"
        type="button"
        :class="{ picked: k === kind }"
        @click="kind = k"
      >
        {{ title }}
      </button>
    </div>
    <div v-if="confirmed && rejected.length" class="hint">
      <label>关联驳回处方
        <select v-model.number="originalId" required>
          <option disabled :value="undefined">选择要重开的原方</option>
          <option v-for="o in rejected" :key="o.id" :value="o.id">#{{ o.id }} · {{ o.itemName }} × {{ o.quantity }}</option>
        </select>
      </label>
      <p v-if="original">已退款 · {{ original.document?.reason }}</p>
      <small>请逐张处理，重开后需对新处方缴费。无需重开时，可在原方登记原因。</small>
    </div>
    <PresetChooser v-if="confirmed" kind="RX" @apply="applyRx" />
    <label v-if="confirmed" class="rx-search">
      <span>检索药品 <small class="muted" role="status">可选 {{ options.length }} 种</small></span>
      <input type="search" v-model="query" aria-label="检索药品" placeholder="通用名、拼音简码、规格、编码或厂家"
        @input="searchDrug" @keydown.enter.prevent />
    </label>
    <div class="row">
      <label class="stretch"
        >项目<select :value="itemId" @change="selectDrug" required>
          <option v-if="confirmed" :value="0" disabled>请选择药品和规格</option>
          <option v-for="i in options" :key="i.id" :value="i.id">{{ i.name }} · {{ money(i.price) }}</option>
        </select></label
      >
      <label v-if="kind === 'RX'"
        >数量<input type="number" v-model.number="quantity" min="1" :max="available || 1" :disabled="!chosen" required
      /></label>
    </div>
    <p v-if="selectedDrug && chosen" class="selected-rx">
      <b>{{ selectedDrug.name }} · {{ selectedDrug.spec }} / {{ selectedDrug.unit }}</b>
      <small>{{ selectedDrug.manufacturer || '厂家未登记' }} · {{ selectedDrug.code }} · {{ money(selectedDrug.priceFen) }}/{{ selectedDrug.unit }}</small>
    </p>
    <p v-if="confirmed && !options.length && query.trim()" class="hint">未找到匹配的在库药品，请更换关键词。</p>
    <p v-else-if="confirmed && !options.length" class="hint">当前没有可开立的药品，请联系药房核对库存和有效期。</p>
    <p v-else-if="confirmed && chosen && quantity > available" class="hint">
      本次最多可开立 {{ available }} 个包装单位。
    </p>
    <template v-if="confirmed && chosen">
      <div class="usage-fields">
        <label>用法<input v-model.trim="usage.route" maxlength="30" required /></label>
        <label>单次用量<input v-model.trim="usage.dose" maxlength="40" required /></label>
        <label>使用频次<input v-model.trim="usage.frequency" maxlength="40" required /></label>
        <label
          >天数<input
            v-model.number="usage.days"
            type="number"
            min="1"
            max="365"
            inputmode="numeric"
            required
        /></label>
      </div>
    </template>
    <label v-if="!confirmed || chosen">备注<input v-model="instruction" placeholder="仅用于教学演示" maxlength="160" /></label>
    <template v-if="confirmed && chosen">
      <div class="hint rx-safety">
        <b>过敏史</b>　{{ allergy || '未记录，请向患者核实' }}
        <template v-if="duplicates.length">
          <p role="alert">同品规处方　{{ duplicates.map(d => '#' + d.id + ' × ' + d.quantity).join('、') }}</p>
          <label class="rx-switch"><input v-model="duplicateReviewed" type="checkbox" required />
            已核实本次就诊重复开立同品规药品的必要性</label>
        </template>
      </div>
      <label class="rx-switch"><input v-model="reviewed" type="checkbox" required />
        已核对药品、用法及用量和过敏史{{ templateTitle ? '（参考「' + templateTitle + '」）' : '' }}</label>
    </template>
    <div class="row">
      <b>合计 {{ money((chosen?.price || 0) * quantity) }}</b
      ><button
        class="primary last"
        :disabled="
          !chosen ||
          h.busy ||
          needsReview ||
          (confirmed && (quantity < 1 || quantity > available))
        "
      >
        {{ confirmed ? '确认开方' : '提交申请' }}
      </button>
    </div>
  </form>
</template>

<style scoped>
.rx-search span { display: flex; justify-content: space-between; align-items: center; }
.selected-rx { margin: 0; display: grid; gap: 4px; overflow-wrap: anywhere; }
.selected-rx small { font-size: 13px; color: var(--mid, #475569); }
.order-form .stretch { min-width: 0; }

.order-form .rx-switch {
  display: flex;
  flex-direction: row;
  align-items: center;
  min-height: 40px;
  gap: 8px;
}
.rx-safety { overflow-wrap: anywhere; margin: 0; }
.rx-switch input {
  flex: 0 0 18px;
  width: 18px;
  height: 18px;
  accent-color: #007c70;
}
.usage-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.usage-fields label,
.usage-fields input {
  min-width: 0;
  width: 100%;
}
@media (max-width: 480px) {
  .usage-fields {
    grid-template-columns: 1fr;
  }
}
</style>

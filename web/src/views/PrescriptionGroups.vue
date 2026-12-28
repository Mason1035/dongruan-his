<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../api'
import type { RxGroup } from '../clinical'
import { useHis } from '../store'
import { usableStock, type Item } from '../types'
import { duplicate } from './rx/stages'
import { confirm, money, requestKey, success } from '../utils'
import RxGroupEditor from './RxGroupEditor.vue'

const p = defineProps<{ id: number; noteRevision: number; orders: Item[]; allergy: string }>()
const emit = defineEmits(['created'])
const h = useHis()
const open = ref(false)
const busy = ref(false)
const editing = ref(false)
const editTarget = ref<RxGroup>()
const error = ref('')
const groups = ref<RxGroup[]>([])
const id = ref(0)
const reviewed = ref(false)
const selected = computed(() => groups.value.find((g) => g.id === id.value))
const rows = computed(() => (selected.value?.lines || []).map((line) => {
  const drug = h.drugs.find((d) => d.id === line.itemId)
  return {
    ...line, drug, stock: drug ? usableStock(drug) : 0,
    amount: (drug?.priceFen ?? 0) * line.quantity,
  }
}))
const available = computed(() => rows.value.length >= 2 && rows.value.every((row) => row.stock >= row.quantity))
const amount = computed(() => rows.value.reduce((sum, item) => sum + item.amount, 0))
const stock = computed(() => rows.value.map((row) => [row.itemId, row.amount, row.stock].join('-')).join('|'))
const key = requestKey()
const duplicates = computed(() => rows.value.flatMap(row => duplicate(p.orders, row.itemId)))
const duplicateReviewed = ref(false)
const needsReview = computed(() => !reviewed.value || (!!duplicates.value.length && !duplicateReviewed.value))
watch([id, stock, () => p.noteRevision, () => p.allergy,
  () => duplicates.value.map(o => o.id + ':' + o.orderState).join('|')], () => {
  reviewed.value = false
  duplicateReviewed.value = false
})

async function list(name = '') {
  reviewed.value = false
  duplicateReviewed.value = false
  groups.value = await api<RxGroup[]>('/rx-groups')
  const group = groups.value.find((g) => g.title === name) || groups.value[0]
  id.value = group?.id || 0
}
async function update(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function show() {
  open.value = true
  groups.value = []
  editing.value = false
  void update(() => list())
}
function edit(group?: RxGroup) {
  editTarget.value = group
  error.value = ''
  reviewed.value = false
  editing.value = true
}
function save(group: RxGroup) {
  void update(async () => {
    await api('/rx-groups', group, 'PUT')
    success('组合已保存，可核对后开立')
    editing.value = false
    await list(group.title)
  })
}
async function remove() {
  const item = selected.value
  if (!item || !(await confirm('删除个人组合「' + item.title + '」？已开立的处方会保留。', '删除组合', '删除'))) return
  await update(async () => {
    await api('/rx-groups/' + item.id + '?revision=' + item.revision, undefined, 'DELETE')
    success('组合已删除')
    await list()
  })
}
async function issue() {
  const item = selected.value
  if (busy.value || h.busy || !item || needsReview.value || !available.value) return
  const ok = await h.act('/visits/' + p.id + '/rx-groups', {
    expectedPrices:Object.fromEntries(rows.value.map(r=>[r.itemId,r.drug?.priceFen])),
    id: item.id, revision: item.revision, noteRevision: p.noteRevision, reviewed: true, duplicateReviewed: duplicateReviewed.value, requestKey: key,
  }, '已开立 ' + item.lines.length + ' 项，等待缴费')
  if (ok) {
    open.value = false
    emit('created')
  } else {
    reviewed.value = false
    await update(() => list(item.title))
  }
}
</script>
<template>
  <button class="link groups-link" type="button" @click="show">
    <I name="ClipboardPlus" :size="16" />常用处方组合
  </button>
  <ElDialog
    v-if="open" :model-value="true" append-to-body width="610px" class="rx-groups"
    :close-on-click-modal="false" :show-close="!busy && !h.busy" :close-on-press-escape="!busy && !h.busy"
    :title="editing ? (editTarget ? '编辑组合' : '新建组合') : '常用处方组合'" @close="open = false"
  >
    <p v-if="error" role="alert" class="warning">
      {{ error }}
      <button type="button" v-if="!editing" class="link" @click="show">刷新</button>
    </p>
    <RxGroupEditor v-if="editing" :group="editTarget" :busy="busy" @save="save" @cancel="show" />
    <section v-else class="form favorites">
      <div class="buttonrow">
        <b>{{ h.visit(p.id)?.realName }} · 本工号的组合</b>
        <button type="button" class="secondary last" :disabled="busy || h.busy" @click="edit()">
          <I name="Plus" :size="16" />新建组合
        </button>
      </div>
      <p v-if="busy" role="status">正在读取组合…</p>
      <p v-else-if="!groups.length" class="infobar">尚未保存常用组合。可将 2 至 8 种药品保存为一组。</p>
      <template v-else-if="selected">
        <select v-model.number="id" aria-label="选择处方组合" :disabled="h.busy">
          <option v-for="g in groups" :key="g.id" :value="g.id">{{ g.title }}</option>
        </select>
        <div class="buttonrow">
          <span>{{ rows.length }} 项 · 第 {{ selected.revision }} 版</span>
          <button type="button" class="link last" :disabled="h.busy" @click="edit(selected)">编辑组合</button>
          <button type="button" class="link danger" :disabled="h.busy" @click="remove">删除组合</button>
        </div>
        <section v-for="row in rows" :key="row.itemId" class="rx-summary">
          <b>{{ row.drug?.name || '药品已不可用' }} · {{ row.drug?.spec }}</b><small v-if="row.drug?.manufacturer">{{ row.drug.manufacturer }}</small>
          <p>{{ row.quantity }} {{ row.drug?.unit }} · {{ money(row.amount) }}　可用 {{ row.stock }}</p>
          <p>{{ row.usage.route }} · {{ row.usage.dose }} · {{ row.usage.frequency }} · {{ row.usage.days }} 天</p>
          <p v-if="row.instruction">备注　{{ row.instruction }}</p>
          <b v-if="row.stock < row.quantity" class="danger">可用库存不足</b>
        </section>
        <p class="hint">过敏史　{{ allergy || '未记录，请向患者核实' }}</p>
        <template v-if="duplicates.length">
          <b class="danger" role="alert">同品规处方　{{ duplicates.map(o => '#' + o.id + ' ' + o.itemName).join('、') }}</b>
          <label class="review"><input v-model="duplicateReviewed" type="checkbox" />
            已核实本次就诊重复开立同品规药品的必要性</label>
        </template>
        <label class="review"><input v-model="reviewed" type="checkbox" :disabled="!available || h.busy" />
          已逐项核对药品、数量与用法用量及过敏史
        </label>
        <button type="button" class="primary" :disabled="h.restricted('RX_GROUP') || needsReview || !available || h.busy" @click="issue">
          确认开立组合 · {{ money(amount) }}
        </button>
      </template>
    </section>
  </ElDialog>
</template>
<style scoped>
.groups-link { min-height: 44px; margin-bottom: 8px; }
.favorites { gap: 12px; }
.favorites .buttonrow { margin: 0; }
.favorites label.review { min-height: 44px; flex-direction: row; align-items: center; }
.review input { width: 18px; height: 18px; flex-shrink: 0; accent-color: var(--teal); }
.rx-summary { border-top: 1px solid var(--line); padding-top: 12px; overflow-wrap: anywhere; }
.rx-summary p { margin: 4px 0 0; }
</style>

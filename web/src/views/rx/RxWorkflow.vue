<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../../api'
import { useHis } from '../../store'
import { money, vid } from '../../utils'
import type { Item } from '../../types'
import { rxDecision, rxLabels } from './stages'

type Trace = { stage: keyof typeof rxLabels; actor: string; at: string }
const props = defineProps<{ order: Item }>()
const emit = defineEmits<{changed: []}>()
const h = useHis()
const visit = computed(() => h.visit(props.order.registerId))
const drug = computed(() => h.drugs.find(d => d.id === props.order.itemId))
const steps = {
  REVIEW: { label: '审方通过', action: 'reviewRx', check: '已核对处方人、药品品规、数量和用法用量' },
  PREPARING: { label: '调配完成', action: 'prepareRx', check: '已按处方调配并核对实物品规与数量' },
  CHECKING: { label: '复核通过', action: 'checkRx', check: '已复核处方与实物，确认可以通知患者取药' },
}
const step = computed(() => {
  if (props.order.orderState !== 'PAID') return
  const stage = props.order.rxStage || 'REVIEW'
  if (stage === 'REVIEW' || stage === 'PREPARING' || stage === 'CHECKING') return steps[stage]
})
const usage = computed(() => props.order.document?.usage)
const checked = ref(false)
const open = ref(false)
const busy = ref(false)
const error = ref('')
const log = ref<Trace[]>([])
const path = computed(() => '/visits/' + props.order.registerId + '/orders/' + props.order.id)
watch([path, () => props.order.rxStage, () => props.order.orderState], () => {
  open.value = checked.value = false
})
async function show() {
  busy.value = open.value = true
  checked.value = false
  error.value = ''
  log.value = []
  const target = path.value
  try {
    const items = await api<Trace[]>(target + '/pharmacy')
    if (path.value === target) log.value = items
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
async function advance() {
  const next = step.value
  if (!next || !checked.value || !visit.value || !usage.value || busy.value || h.busy || h.offline || error.value) return
  if (await h.act(path.value, { action: next.action }, next.label)) {
    open.value = false
    emit('changed')
  } else {
    checked.value = false
  }
}
</script>
<template>
  <button type="button" class="link" :disabled="h.busy || busy || !visit" @click="show">
    {{ step?.label || '药房记录' }}
  </button>
  <button v-if="order.orderState === 'PAID' && order.rxStage === 'READY'" type="button"
    class="link" :disabled="h.busy || !visit || h.offline" @click="h.handle(order, 'dispense').then(ok => ok && emit('changed'))">
    发药
  </button>
  <ElDialog v-if="open" :model-value="true" append-to-body :title="step?.label || '药房记录'"
    class="rx-step" width="500px" @close="open = false">
    <form class="form rx-confirm" @submit.prevent="advance">
      <b>{{ visit?.realName }}　{{ vid(order.registerId) }}　处方 #{{ order.id }}</b>
      <div class="rx-drug">
        <strong>{{ order.itemName }} × {{ order.quantity }} {{ drug?.unit }}　{{ money(order.unitPrice * order.quantity) }}</strong>
        <p>{{ drug?.code }}　{{ drug?.spec }}　{{ drug?.manufacturer || '厂家未登记' }}</p>
        <p v-if="usage">{{ usage.route }} · {{ usage.dose }} · {{ usage.frequency }} · {{ usage.days }} 天</p>
        <p v-else class="danger">原方用法不完整，请联系开方医生核实。</p>
        <p v-if="order.instruction">备注　{{ order.instruction }}</p>
        <p v-if="rxDecision(order)">{{ rxDecision(order) }}</p>
      </div>
      <div v-if="busy" role="status">正在加载经办记录…</div>
      <div v-else-if="error" role="alert">{{ error }} <button type="button" class="link" @click="show">重试</button></div>
      <ol v-else-if="log.length">
        <li v-for="entry in log" :key="entry.stage">
          <b>{{ rxLabels[entry.stage] }}</b><span>{{ entry.actor }}</span>
          <time>{{ entry.at.slice(0,19).replace('T',' ') }}</time>
        </li>
      </ol>
      <small v-else>暂无分步经办记录</small>
      <template v-if="step">
        <label class="verify"><input type="checkbox" v-model="checked" :disabled="busy || !!error || !usage" />{{ step.check }}</label>
        <button class="primary" :disabled="!checked || !visit || h.busy || h.offline || busy || !!error || !usage">确认{{ step.label }}</button>
      </template>
    </form>
  </ElDialog>
</template>
<style scoped>
.rx-confirm { overflow-wrap:anywhere; }
.rx-drug { background:var(--soft,#eff6ff); padding:12px; border-radius:6px; }
.rx-drug p { margin:6px 0 0; }
ol { list-style:none; margin:0; padding:0; }
li { display:flex; gap:8px; flex-wrap:wrap; border-bottom:1px solid var(--line); padding:8px 0; }
time { margin-left:auto; font-size:12px; color:var(--mid); font-variant-numeric:tabular-nums; }
.rx-confirm .verify { flex-direction:row; align-items:center; min-height:44px; }
.verify input { width:18px; height:18px; flex-shrink:0; }
</style>

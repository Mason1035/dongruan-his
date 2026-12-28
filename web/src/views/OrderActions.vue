<script setup lang="ts">
import { ref, defineAsyncComponent } from 'vue'
import { actionLabel } from '../clinical'
import LabReadings from './LabReadings.vue'
import { ElDialog } from 'element-plus'
import type { Item, Reading } from '../types'
import { useHis } from '../store'
import { unresolved } from './rx/stages'
const RxWorkflow = defineAsyncComponent(() => import('./rx/RxWorkflow.vue'))
const WorkflowDialog = defineAsyncComponent(() => import('./WorkflowDialog.vue'))
const h = useHis()
const working = ref(false)
const p = defineProps<{ order: Item; mode?: string }>()
const emit = defineEmits(['changed'])
const reporting = ref(false),
  text = ref('')
const rows = ref<Reading[]>([])
const reason = ref('')
const reversal = ref<'reject' | 'return'>()
const resolving = ref(false)
const explanation = ref('')
async function closeRx() {
  const o = p.order
  if (h.busy || h.offline || !unresolved(o) || !explanation.value.trim()) return
  if (await h.act('/visits/' + o.registerId + '/orders/' + o.id, {
      action: 'closeRx', text: explanation.value.trim(),
    }, '已登记处理结果')) {
    resolving.value = false
    emit('changed')
  }
}
function openReversal(mode: 'reject' | 'return') {
  reason.value = ''
  reversal.value = mode
}
async function reverse() {
  if (!reversal.value || !reason.value.trim()) return
  if (await h.handle(p.order, reversal.value, reason.value.trim())) {
    reversal.value = undefined
    emit('changed')
  }
}
async function act(action: string) {
  if (
    await h.handle(
      p.order,
      action,
      text.value,
      action === 'report' && rows.value.length ? rows.value : undefined,
    )
  ) {
    reporting.value = false
    emit('changed')
  }
}
</script>
<template>
  <template v-if="order.orderState === 'UNPAID'">
    <button
      v-if="h.can('REG', 'PATIENT') && (!mode || mode === 'billing')"
      class="link"
      @click="h.payLine(p.order)"
    >
      {{ h.role === 'PATIENT' ? '去缴费' : '收款' }}
    </button>
    <button
      v-if="mode === 'billing' && h.can('REG') && h.unpaidFor(order.registerId).length > 1"
      class="link"
      @click="h.payTogether(order.registerId)"
    >
      合并收款
    </button>
    <button v-if="!mode && h.can('DOCTOR')" class="link danger" @click="act('void')">作废</button>
  </template>
  <RxWorkflow v-if="order.kind === 'RX' && h.can('PHARMACY') && (!mode || mode === 'pharmacy') && order.orderState !== 'UNPAID'"
    :order="order" @changed="emit('changed')" />
  <button v-if="!mode && h.can('DOCTOR') && unresolved(order) && h.visit(order.registerId)?.visitState === 'IN_VISIT'"
    class="link" @click="explanation = ''; resolving = true">登记不重开</button>
  <ElDialog v-if="resolving && unresolved(order)" :model-value="true" title="处理驳回处方" width="440px"
    append-to-body @close="resolving = false">
    <form class="form" @submit.prevent="closeRx">
      <b>{{ h.visit(order.registerId)?.realName }}　#{{ order.id }} · {{ order.itemName }} × {{ order.quantity }}</b>
      <p class="hint">药房已退款 · {{ order.document?.reason }}</p>
      <p>登记后本张处方不再提示重开，原因将同步给患者。需要重开请返回「开立处方」选择关联原方。</p>
      <label>不重开原因<textarea v-model.trim="explanation" maxlength="120" required rows="3" /></label>
      <button class="primary" :disabled="!explanation || h.busy || h.offline">确认不重开</button>
    </form>
  </ElDialog>
  <template v-if="order.orderState === 'PAID'">
    <template v-if="h.can('REG') && (!mode || mode === 'billing')">
      <span v-if="order.refundable === false" class="muted">执行中，不能退费</span>
      <button v-else class="link danger" :disabled="h.restricted('REFUND')" @click="act('refund')">退费</button>
    </template>
    <button
      v-if="order.kind === 'RX' && h.can('PHARMACY') && (!mode || mode === 'pharmacy')"
      class="link danger"
      @click="openReversal('reject')"
    >
      审方驳回
    </button>
    <template v-if="order.kind !== 'RX' && h.can(order.kind) && (!mode || mode === 'tests')">
      <button class="link" @click="working = true">{{ actionLabel(order) }}</button>
      <button v-if="!order.progress" class="link" :disabled="h.restricted(order.kind+'_QUICK')" @click="reporting = true">录入结果</button>
    </template>
  </template>
  <button
    v-if="
      order.orderState === 'DONE' &&
      order.kind === 'RX' &&
      h.can('PHARMACY') &&
      (!mode || mode === 'pharmacy')
    "
    class="link danger"
    :disabled="h.restricted('RETURN_DRUG')"
    @click="openReversal('return')"
  >
    退药
  </button>
  <WorkflowDialog
    v-if="working && order.orderState === 'PAID' && order.kind !== 'RX' && h.can(order.kind)"
    :order="order"
    @changed="emit('changed')"
    @close="working = false"
  />
  <ElDialog
    v-if="reversal"
    :model-value="true"
    append-to-body
    :title="reversal === 'reject' ? '审方驳回' : '办理退药'"
    width="420px"
    @close="reversal = undefined"
  >
    <form class="form" @submit.prevent="reverse">
      <b>{{ h.visit(order.registerId)?.realName }}　{{ order.itemName }} × {{ order.quantity }}</b>
      <label
        >{{ reversal === 'reject' ? '驳回原因' : '退药原因' }}
        <textarea
          v-model="reason"
          maxlength="120"
          required
          rows="3"
          placeholder="填写核对原因，请勿输入隐私信息"
        />
      </label>
      <p class="hint">
        {{
          reversal === 'reject'
            ? '尚未发药，确认后释放预留并退款，患者可回原诊室核对。'
            : '核对原处方后按原数量退回库存并退款。'
        }}原因将同步给患者及接诊医生。
      </p>
      <button class="primary" :disabled="h.busy || !reason.trim()">核对退款</button>
    </form>
  </ElDialog>
  <ElDialog
    v-if="reporting && !order.progress && order.orderState === 'PAID'"
    :model-value="true"
    append-to-body
    title="录入结果"
    width="475"
    @close="reporting = false"
  >
    <form class="form" @submit.prevent="act('report')">
      <b>{{ h.visit(order.registerId)?.realName }}　{{ order.itemName }}</b>
      <LabReadings v-if="order.kind === 'LAB'" v-model="rows" />
      <label
        >结果或处置记录<textarea
          v-model="text"
          maxlength="1000"
          rows="5"
          placeholder="请填写模拟执行结果"
          required
        />
      </label>
      <p class="hint">确认患者和申请项目无误后提交，提交后该项目标记为已完成，结果同步到医生和患者端。</p>
      <button class="primary" :disabled="h.busy || !text.trim()">提交结果并完成执行</button>
    </form>
  </ElDialog>
</template>

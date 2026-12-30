<script setup lang="ts">
import { useGrid } from '../desk/grid'
import GridPick from '../desk/GridPick.vue'
import GridHead from '../desk/GridHead.vue'
import GridTools from '../desk/GridTools.vue'

import { computed, ref, watch, nextTick } from 'vue'
import type { Jump } from '../desk/workspace'
import AmendmentForm from './clinical/AmendmentForm.vue'
import CriticalList from './clinical/CriticalList.vue'
import SampleTrace from './clinical/SampleTrace.vue'
import Stockroom from './Stockroom.vue'
import { rxQueue } from './rx/stages'
import { useHis } from '../store'
import { money, ticket, vid, matches, status, time, kinds } from '../utils'
import { usePages } from '../records'
import OrderActions from './OrderActions.vue'
import WindowVerification from './WindowVerification.vue'
import TradeList from './TradeList.vue'
import CashLedger from './CashLedger.vue'
import StockMovements from './StockMovements.vue'
import ListPager from './ListPager.vue'
import ClinicalProgress from './ClinicalProgress.vue'
import { stageLabels } from '../clinical'
const search=ref<HTMLInputElement>()
const emit=defineEmits<{consumed:[]}>()
const p = defineProps<{ mode: string; jump?:Jump }>(),
  h = useHis()
const products = computed(() => new Map(h.drugs.map(d => [d.id, d])))
const isRx = p.mode === 'pharmacy',
  billing = p.mode === 'billing'
const q = ref(''),
  type = ref(''),
  stage = ref(''),
  filter = ref(billing ? 'UNPAID' : 'PAID')
const tabset = computed(() => {
  if (billing)
    return { UNPAID: '待收费', PAID: '可退费', REFUNDED: '已退费', ledger: '收支流水', trades: '支付记录', verify: '建卡核验' }
  if (isRx)
    return {
      PAID: '待发药',
      DONE: '已发药',
      RETURNED: '已退药',
      REFUNDED: '已退费',
      stock: '药库管理',
      moves: '出入库记录',
    }
  return { PAID: '待执行', UNPAID: '待缴费申请', DONE: '已完成', REFUNDED: '已退费', VOID: '已作废' }
})
const stages = computed(() => {
  if (isRx) return Object.entries(rxQueue)
  const kind = h.role === 'ADMIN' ? type.value : h.role
  return Object.entries({
    READY: '未开始',
    ...(!kind || kind === 'CHECK' ? {
      SCHEDULED: stageLabels.SCHEDULED, REVIEW: stageLabels.REVIEW, REWORK: stageLabels.REWORK,
    } : {}),
    ...(!kind || kind === 'LAB' ? { BARCODED: stageLabels.BARCODED, COLLECTED: stageLabels.COLLECTED } : {}),
    ...(!kind || kind === 'TREAT' ? { SIGNED_IN: stageLabels.SIGNED_IN, RECORDED: stageLabels.RECORDED } : {}),
  })
})
const includeEarlier = ref(true)
const working = (o: { orderState: string }) => ['PAID', 'UNPAID'].includes(o.orderState)
const sources = computed(() =>
  includeEarlier.value ? [...(h.board.carryOrders || []).filter(working), ...h.orders] : h.orders,
)
const docs = computed(() =>
  sources.value.filter(
    (o) => billing
      ? o.orderState !== 'PAID' || o.refundable !== false
      : (isRx ? o.kind === 'RX' : o.kind !== 'RX') && (!type.value || type.value === o.kind),
  ),
)
const matching = computed(() =>
  docs.value.filter((o) => {
    const v = h.visit(o.registerId)
    if (!v || o.orderState !== filter.value || (stage.value && stage.value !== (isRx ? o.rxStage || 'REVIEW' : o.progress?.stage || 'READY')))
      return false
    return matches(v, q.value) || o.itemName.includes(q.value.trim()) || !!o.progress?.barcode?.includes(q.value.trim())
  }),
)
const { rows: rows,grid,sort,descending,only,picked,visible }=useGrid('orders-'+p.mode+'-'+h.role,matching,{
  ticket: {label:'候诊号', value:o=>h.visit(o.registerId)?.queueNo},
  name: {label:'患者姓名', value:o=>h.visit(o.registerId)?.realName},
  item: {label:'项目', value:o=>o.itemName},
  amount: {label:'总额', value:o=>o.unitPrice*o.quantity, optional:true},
  state: {label:'状态', value:o=>status(o)}
},()=>[q.value,h.day,type.value,stage.value,filter.value,includeEarlier.value])
const { page, pages, total, current, reset } = usePages(rows)
watch([filter, () => h.day], () => {
  q.value = ''
  type.value = ''
  stage.value = ''
  reset()
})
watch(type, () => (stage.value = ''))
watch([q,type,stage,includeEarlier,sort,descending,only], reset)
const locked = computed(() => sources.value.filter((o) => o.orderState === 'PAID' && o.refundable === false).length)
watch(()=>p.jump,async jump=>{
  if(!jump || jump.key!==p.mode) return
  filter.value=jump.state
  stage.value=type.value=''
  includeEarlier.value=true
  await nextTick()
  if(p.jump!==jump) return
  q.value=jump.term
  reset()
  emit('consumed')
  await nextTick()
  search.value?.focus()
}, {immediate:true})
</script>
<template>
  <CriticalList v-if="p.mode==='tests' && ['LAB','CHECK'].includes(h.role)" summary />
  <section class="panel workspace">
    <div class="tabs">
      <button v-for="(title, k) in tabset" :key="k" :class="{ on: filter === k }" @click="filter = String(k)">
        {{ title
        }}<small v-if="['PAID', 'UNPAID'].includes(String(k))">{{
          docs.filter((d) => d.orderState === k).length
        }}</small
        ><small v-if="k === 'stock' && h.low.length">{{ h.low.length }} 项预警</small>
      </button>
    </div>
    <WindowVerification v-if="billing && filter === 'verify'" registration-only />
    <TradeList v-else-if="billing && filter === 'trades'" />
    <CashLedger v-else-if="billing && filter === 'ledger'" />
    <StockMovements v-else-if="isRx && filter === 'moves'" />
    <Stockroom v-else-if="isRx && filter === 'stock'" />
    <template v-else>
      <div class="toolbar staff-toolbar-orders">
        <label class="finder"
          ><I name="Search" /><input
            ref="search" v-model="q"
            :placeholder="p.mode === 'tests' && h.can('LAB') ? '姓名、就诊号、项目或条码' : '姓名、就诊号或项目'"
            type="search"
            aria-label="筛选工作记录"
        /></label>
        <select v-if="p.mode === 'tests' && h.role === 'ADMIN'" v-model="type" aria-label="项目类型">
          <option value="">全部医技项目</option>
          <option value="CHECK">检查</option>
          <option value="LAB">检验</option>
          <option value="TREAT">处置</option>
        </select>
        <select v-if="(isRx || p.mode === 'tests') && filter === 'PAID'" v-model="stage" aria-label="执行进度">
          <option value="">全部执行进度</option>
          <option v-for="[code, name] in stages" :key="code" :value="code">{{ name }}</option>
        </select>
        <GridTools  :grid="grid"><span>项目合计 {{ money(picked.reduce((s,o)=>s+o.unitPrice*o.quantity,0)) }}</span></GridTools>
      <button class="icon-btn last" aria-label="刷新记录" @click="h.pickDay(h.day)" :disabled="h.pending">
          <I name="RefreshCw" :size="16" />
        </button>
      </div>
      <label v-if="h.day === h.today && ['PAID', 'UNPAID'].includes(filter)" class="carry-check">
        <input type="checkbox" v-model="includeEarlier" /> 包含往日未完成项目
      </label>
      <p v-if="billing && filter === 'PAID' && locked" class="locked-bills">
        另有 {{ locked }} 项正在执行，不能办理退费。
      </p>
      <div
        class="scroll"
        tabindex="0"
        role="region"
        :aria-label="billing ? '挂号收费列表' : isRx ? '药房发药列表' : '医技执行列表'"
      >
        <table :class="{'grid-fixed':grid.fixed}" class="grid-data staff-table staff-workorders">
          <thead>
            <tr>
              <GridHead :grid="grid" field="ticket" label="候诊号" :page="current"/>
              <GridHead :grid="grid" field="name" label="患者姓名"/>
              <GridHead :grid="grid" field="item" label="项目"/>
              <th v-if="h.role !== 'REG'">医嘱备注 / 结果</th>
              <GridHead :grid="grid" field="amount" label="总额"/>
              <GridHead :grid="grid" field="state" label="状态"/>
              <th class="end">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="o in current" :key="o.id" class="staff-card">
              <td class="ticket cell-ticket"><GridPick  :grid="grid" :id="o.id" :label="vid(o.registerId)+o.itemName+'医嘱'+o.id"/>{{ ticket(h.visit(o.registerId)!.queueNo) }}</td>
              <td data-label="患者">
                <b>{{ h.visit(o.registerId)?.realName }}</b
                ><small>{{ vid(o.registerId) }}</small>
                <small class="carry-day" v-if="h.visit(o.registerId)?.visitDay !== h.day"
                  >{{ h.visit(o.registerId)?.visitDay }} 就诊</small
                >
              </td>
              <td class="cell-full" data-label="项目">
                {{ o.itemName }} × {{ o.quantity
                }}<small v-if="isRx && products.get(o.itemId)?.manufacturer">{{ products.get(o.itemId)?.manufacturer }}</small>
                <small>{{ kinds[o.kind] }} · {{ time(o.createdAt) }}</small>
              </td>
              <td v-if="h.role !== 'REG'" class="wrap cell-full" data-label="医嘱备注 / 结果">
                <div v-if="o.document?.usage">
                  {{ o.document.usage.route }} · {{ o.document.usage.dose }} ·
                  {{ o.document.usage.frequency }} · {{ o.document.usage.days }} 天
                </div>
                {{ o.report || o.instruction || (o.document?.usage || o.progress ? '' : '—') }}
                <ClinicalProgress v-if="p.mode === 'tests'" :order="o" compact />
                <small v-if="o.document?.decision"
                  >{{ o.document.decision === 'REJECTED' ? '审方驳回' : '退药' }} ·
                  {{ o.document.reason }}</small
                >
              </td>
              <td v-if="visible('amount')" class="cell-amount" data-label="总额">{{ money(o.unitPrice * o.quantity) }}</td>
              <td class="cell-status">
                <span class="tag" :class="o.orderState">{{
                  billing && o.orderState === 'PAID' ? '已收款' : o.orderState === 'PAID' && o.progress ? '处理中' : status(o)
                }}</span>
              </td>
              <td class="end cell-actions">
                <div class="actions">
                  <OrderActions :order="o" :mode="p.mode" />
                  <template v-if="p.mode==='tests' && h.role===o.kind">
                    <SampleTrace v-if="o.kind==='LAB' && o.progress?.barcode" :order-id="o.id" />
                    <template v-if="o.orderState==='DONE' && o.report">
                      <CriticalList v-if="o.kind==='LAB' || o.kind==='CHECK'" :order="o"/>
                      <AmendmentForm :visit-id="o.registerId" :order-id="o.id" :name="o.itemName" :source="1"/>
                    </template>
                  </template><button
                    v-if="h.can('REG')"
                    class="link"
                    @click="h.view(o.registerId)"
                  >
                    详情
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-if="!total" class="empty"><I name="Inbox" :size="30" />这里还没有匹配的记录</div>
      <ListPager v-model="page" :total="total" :pages="pages" />
    </template>
  </section>
</template>

<style scoped>
.locked-bills { margin: 0 16px 12px; color: var(--mid); }
.carry-check {
  display: flex;
  align-items: center;
  gap: 8px;
  width: fit-content;
  min-height: 44px;
  cursor: pointer;
  color: var(--muted, #516777);
  font-size: 14px;
  padding: 0 16px;
}
.carry-check input {
  accent-color: #007867;
  width: 18px;
  height: 18px;
}
.workspace .carry-day {
  color: var(--night-copy-amber, #98510c);
  font-weight: 600;
}
</style>

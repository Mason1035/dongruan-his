<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { channels } from '../payments'
import { breakdown } from '../reconciliation'
import { money, csv, csvYuan, requestKey } from '../utils'
import { api } from '../api'
import { useHis } from '../store'
import SavePdf from './SavePdf.vue'
import type { Paper } from '../paper'
import type { Receipt } from '../types'
const p = defineProps<{ day: string; receipts: Receipt[] }>()
defineEmits<{ close: [] }>()
// Freeze the report at opening. Matching a cash count against a live, changing total is misleading.
const captured = new Date().toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
const h = useHis()
const scope = ref<'ALL' | 'MINE' | 'ORIGIN'>('ALL')
const operator = h.board.actor.account
const report = computed(() => breakdown(p.receipts, operator))
const selected = computed(() =>
  scope.value === 'ALL' ? p.receipts : scope.value === 'MINE' ? report.value.mine : report.value.original,
)
const label = computed(() =>
  scope.value === 'ALL' ? '全院收退款' : (scope.value === 'MINE' ? '本工号 ' : '原收款工号 ') + operator,
)
const scopeText = computed(
  () =>
    ({
      ALL: '含当日所有渠道收退款，含患者自助及药房退款。',
      MINE: '按实际经办人核对。其他人退回的款项请在“我的原单”查看。',
      ORIGIN: '退款归原收款人，按退款发生日计入。含他人代退，不代表本人实际收付。',
    })[scope.value],
)
const attribution = computed(() => {
  const { byOthers, forOthers, unknown, missingCount } = report.value
  if (scope.value === 'ALL')
    return missingCount ? '有 ' + missingCount + ' 笔退款缺少原收款人，仅计入全院和实际经办。' : ''
  const parts: string[] = []
  for (const [title, group, included] of [
    ['他人退回我的原单', byOthers, 'ORIGIN'],
    ['我代退其他原单', forOthers, 'MINE'],
    ['我经办的退款中，原收款人待核对', unknown, 'MINE'],
  ] as const) {
    if (!group.count) continue
    const marker = scope.value === included ? '已计入本页' : '未计入本页'
    parts.push(title + ' ' + group.count + ' 笔，共 ' + money(group.total) + '，其中现金 ' + money(group.cash) + '（' + marker + '）')
  }
  return parts.join('。')
})
const actual = ref(''),
  note = ref('')
interface Signed {
  id: number
  day: string
  actor: string
  lines: number
  paymentCount: number
  refundCount: number
  paidFen: number
  refundedFen: number
  cashFen: number
  countedFen: number
  differenceFen: number
  note: string
  savedAt: string
}
const history = ref<Signed[]>([]),
  pending = ref(false),
  loading = ref(false),
  saved = ref<Signed>(),
  error = ref(''),
  loaded = ref(false)
const endpoint = '/receipts/reconciliations'
let serial = 0,
  key = requestKey()
async function loadHistory() {
  const turn = ++serial
  loading.value = true
  loaded.value = false
  error.value = ''
  history.value = []
  try {
    const data = await api<Signed[]>(endpoint + '?day=' + p.day + '&scope=' + scope.value)
    if (turn === serial) {
      history.value = data
      loaded.value = true
    }
  } catch (e) {
    if (turn === serial) error.value = (e as Error).message
  } finally {
    if (turn === serial) loading.value = false
  }
}
watch(
  scope,
  () => {
    note.value = ''
    actual.value = ''
    saved.value = undefined
    key = requestKey()
    loadHistory()
  },
  { immediate: true },
)
watch([actual, note], () => {
  key = requestKey()
})
function summarize(title: string, rows: Receipt[]) {
  let paid = 0,
    refund = 0,
    returns = 0
  const paidOrders = new Set<string>()
  for (const r of rows) {
    if (r.amount < 0) {
      refund -= r.amount
      returns++
    } else {
      paid += r.amount
      paidOrders.add(r.bundleNo || '#' + r.id)
    }
  }
  return { title, count: paidOrders.size, returns, paid, refund, net: paid - refund }
}
const rows = computed(() =>
  Object.entries(channels).map(([key, label]) =>
    summarize(
      label,
      selected.value.filter((r) => r.payChannel === key),
    ),
  ),
)
const all = computed(() => summarize('合计', selected.value))
const cash = computed(() => rows.value.find((r) => r.title === channels.CASH)!.net)
const counted = computed(() => {
  const input = actual.value.trim()
  if (!/^-?\d{1,10}(?:\.\d{1,2})?$/.test(input)) return null
  const [whole = '0', fraction = ''] = input.replace('-', '').split('.')
  return (input.startsWith('-') ? -1 : 1) * (Number(whole) * 100 + Number(fraction.padEnd(2, '0')))
})
const invalid = computed(() => !!actual.value && counted.value === null)
const delta = computed(() => (counted.value === null ? null : counted.value - cash.value))
const match = computed(() =>
  delta.value === null
    ? '尚未核对'
    : delta.value === 0
      ? '账实相符'
      : (delta.value > 0 ? '多收 ' : '少收 ') + money(Math.abs(delta.value)),
)
const canSave = computed(
  () =>
    h.role === 'REG' &&
    loaded.value &&
    !pending.value &&
    !saved.value &&
    selected.value.length > 0 &&
    p.day <= h.today &&
    counted.value !== null &&
    (!delta.value || !!note.value.trim()),
)
async function save() {
  if (!canSave.value) return
  pending.value = true
  error.value = ''
  try {
    const record = await api<Signed>(
      endpoint,
      {
        scope: scope.value,
        day: p.day,
        ids: selected.value.map((r) => r.id),
        previousId: history.value[0]?.id || 0,
        countedFen: counted.value,
        note: note.value,
        requestKey: key,
      },
      'POST',
    )
    saved.value = record
    history.value = [record, ...history.value].slice(0, 20)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    pending.value = false
  }
}
function signPaper(r: Signed): Paper {
  return {
    title: '交班核对单',
    subtitle: r.day + '    /    ' + label.value + '    /    单号 #' + r.id,
    rows: [
      ['核对人', r.actor],
      ['保存时间', r.savedAt.replace('T', ' ')],
      ['流水明细', r.lines + ' 条'],
      ['收款', r.paymentCount + ' 单    ' + money(r.paidFen)],
      ['退款', r.refundCount + ' 笔    ' + money(r.refundedFen)],
      ['累计净收', money(r.paidFen - r.refundedFen)],
      ['账面现金净额', money(r.cashFen)],
      ['实点现金净额', money(r.countedFen)],
      ['差异（实点减账面）', money(r.differenceFen)],
      ['交班说明', r.note || '无'],
      ['归属规则', scopeText.value],
      ['核算范围', '当日截至核对时，合并支付按一单计，退款按退款流水计。此单不封账，后续流水可另行复核。'],
    ],
  }
}
function print() {
  window.print()
}
function download() {
  csv('东软云医疗-日结核对-' + p.day, [
    ['东软云医疗 · 模拟日结', p.day, '制表时间', captured],
    ['核对范围', label.value, '明细行', selected.value.length, '交班单号', saved.value?.id || '未保存'],
    ['渠道', '收款单数', '退款笔数', '收款（元）', '退款（元）', '净额（元）'],
    ...[...rows.value, all.value].map((r) => [
      r.title,
      r.count,
      r.returns,
      csvYuan(r.paid),
      csvYuan(r.refund),
      csvYuan(r.net),
    ]),
    ['账面现金净额（元）', '实点现金净额（元）', '差异（实点减账面，元）', '核对结果'],
    [
      csvYuan(cash.value),
      counted.value === null ? '未填写' : csvYuan(counted.value),
      delta.value === null ? '未填写' : csvYuan(delta.value),
      match.value,
    ],
    ['归属规则', scopeText.value, attribution.value],
    ['交班说明', note.value],
  ])
}
</script>
<template>
  <ElDialog
    append-to-body
    :model-value="true"
    class="daily-closing"
    :width="720"
    title="日结核对"
    @close="$emit('close')"
  >
    <article class="daily-sheet">
      <div class="scope row">
        <div class="tabs">
          <button :disabled="pending" :class="{ on: scope === 'ALL' }" @click="scope = 'ALL'">全院</button>
          <button
            v-if="h.role === 'REG'"
            :disabled="pending"
            :class="{ on: scope === 'MINE' }"
            @click="scope = 'MINE'"
          >
            我的经办
          </button>
          <button
            v-if="h.role === 'REG'"
            :disabled="pending"
            :class="{ on: scope === 'ORIGIN' }"
            @click="scope = 'ORIGIN'"
          >
            我的原单
          </button>
        </div>
      </div>
      <p class="scope-tip">
        {{ scopeText }} <b v-if="attribution">{{ attribution }}</b>
      </p>
      <header>
        <div>
          <b>东软云医疗 · 模拟日结单</b>
          <p>{{ day }} · {{ label }} · {{ selected.length }} 条明细</p>
        </div>
        <div class="end">
          <small>当日净收款</small><strong>{{ money(all.net) }}</strong>
        </div>
      </header>
      <div class="scroll">
        <table>
          <thead>
            <tr>
              <th>模拟渠道</th>
              <th>收款单 / 退款笔</th>
              <th>收款</th>
              <th>退款</th>
              <th>净额</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in [...rows, all]" :key="r.title">
              <td>{{ r.title }}</td>
              <td data-title="笔数">{{ r.count }} / {{ r.returns }}</td>
              <td data-title="收款">{{ money(r.paid) }}</td>
              <td data-title="退款">{{ money(r.refund) }}</td>
              <td data-title="净额">{{ money(r.net) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="cash-check">
        <label
          >实点现金净额（元）<input
            v-model.trim="actual"
            :disabled="pending || !!saved"
            type="text"
            inputmode="decimal"
            placeholder="选填，扣除备用金"
            maxlength="14"
            :aria-invalid="invalid"
        /></label>
        <p>
          账面现金净额　<b>{{ money(cash) }}</b>
        </p>
        <strong aria-live="polite" :class="{ danger: delta || invalid, matched: delta === 0 }">{{
          invalid ? '请输入至多两位小数' : match
        }}</strong>
      </div>
      <section class="handover">
        <label v-if="h.role === 'REG' && !saved"
          >交班说明{{ delta ? '（有差异时必填）' : '' }}
          <input v-model.trim="note" placeholder="请勿填写患者信息" maxlength="160" :disabled="pending" />
        </label>
        <div class="sign-row" v-if="h.role === 'REG' && !saved">
          <small v-if="!selected.length">当前范围暂无流水</small>
          <small v-else-if="day > h.today">暂不能核对未来日期</small>
          <small v-else-if="counted === null">填写实点金额后可保存</small>
          <small v-else>按截至制表时的累计金额核对</small>
          <button class="primary" :disabled="!canSave" @click="save">
            {{ pending ? '正在保存…' : '保存交班记录' }}
          </button>
        </div>
        <p v-if="saved" role="status" class="matched">已保存交班单 #{{ saved.id }} · {{ saved.actor }}</p>
        <p role="alert" v-if="error" class="danger">
          {{ error }} <button class="link" v-if="!loaded" @click="loadHistory">重试</button>
        </p>
        <details>
          <summary>{{ loading ? '正在查找…' : '当日交班记录（最近 ' + history.length + ' 份）' }}</summary>
          <div v-for="r of history" :key="r.id" class="saved-row">
            <b>#{{ r.id }}　{{ r.actor }}　{{ r.savedAt.slice(11, 19) }}</b>
            <div>
              净收 {{ money(r.paidFen - r.refundedFen) }}　实点现金 {{ money(r.countedFen) }}　差异
              {{ money(r.differenceFen) }}
            </div>
            <p v-if="r.note">{{ r.note }}</p>
            <SavePdf label="交班单" :paper="() => signPaper(r)" />
          </div>
        </details>
      </section>
      <p class="print-count">
        账面现金净额 {{ money(cash) }}　实点现金净额 {{ counted === null ? '未填写' : money(counted) }}<br />
        差异（实点减账面） {{ delta === null ? '未填写' : money(delta) }}　{{ match }}
        <span v-if="!saved && note"><br />交班说明 {{ note }}</span>
      </p>
      <p v-if="saved" class="print-count">交班单 #{{ saved.id }} · {{ saved.actor }}　{{ saved.note }}</p>
      <footer>
        制表时间　{{
          captured
        }}（北京时间）<br />按收退款发生日汇总，合并收款按一单计，退款按明细计。仅供核对，不封账。
      </footer>
    </article>
    <template #footer>
      <button class="secondary" @click="$emit('close')">关闭</button>
      <button class="secondary" :disabled="invalid" @click="download">
        <I name="Download" :size="16" />导出日结单
      </button>
      <button class="primary" :disabled="invalid" @click="print">
        <I name="Printer" :size="16" />打印日结单
      </button>
    </template>
  </ElDialog>
</template>
<style scoped>
.scope-tip {
  line-height: 1.6;
  font-size: 13px;
  color: var(--mid);
  overflow-wrap: anywhere;
}
.scope-tip b {
  color: var(--text);
}
.scope .tabs {
  max-width: 100%;
  flex-wrap: wrap;
  overflow: visible;
}
.scope .tabs button {
  padding-inline: 10px;
  min-height: 42px;
}
@media screen and (max-width: 420px) {
  .scope .tabs button {
    padding-inline: 6px;
    font-size: 13px;
  }
}

.daily-sheet {
  display: grid;
  gap: 17px;
  font-variant-numeric: tabular-nums;
  min-width: 0;
  color: var(--text);
}
.daily-sheet > * {
  min-width: 0;
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
  border-radius: 12px;
  background: linear-gradient(115deg, #e5f7f1, #eef7f8);
  padding: 15px 19px;
  color: var(--teal-dark);
}
header b {
  font-size: 16px;
  display: block;
  margin-bottom: 4px;
}
header strong {
  display: block;
  font-size: 24px;
}
header :is(small, p) {
  font-size: 13px;
}
th,
td {
  padding: 8px 9px;
  height: 42px;
  text-align: right;
  font-size: 13px;
}
tr > :first-child {
  text-align: left;
}
tbody tr:last-child {
  font-weight: 650;
  background: var(--night-well, #f6f9fb);
}
.cash-check {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px 24px;
  font-size: 13px;
}
.cash-check input {
  display: block;
  width: 181px;
  margin-top: 6px;
}
.cash-check strong {
  font-size: 14px;
}
.matched {
  color: var(--teal-dark);
}
footer {
  font-size: 12px;
  color: var(--mid);
  line-height: 1.65;
}
.print-count {
  display: none;
}
@media screen and (max-width: 630px) {
  .daily-sheet .scroll {
    overflow: visible;
  }
  .daily-sheet table,
  .daily-sheet tbody {
    display: block;
  }
  .daily-sheet thead {
    position: absolute;
    clip-path: inset(50%);
    width: 1px;
    height: 1px;
    overflow: hidden;
  }
  .daily-sheet tr {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 5px 7px;
    padding: 9px 6px;
  }
  .daily-sheet tr + tr {
    border-top: 1px solid var(--hair);
  }
  .daily-sheet td {
    display: block;
    height: auto;
    padding: 0;
    border: 0;
    text-align: left;
    font-size: 12px;
    white-space: normal;
    overflow-wrap: anywhere;
  }
  .daily-sheet td:first-child {
    font-weight: 620;
    font-size: 13px;
  }
  .daily-sheet td:nth-child(2) {
    grid-column: 2/4;
    text-align: right;
    color: var(--mid);
  }
  .daily-sheet td:last-child {
    color: var(--teal-dark);
    text-align: right;
  }
  .daily-sheet td:nth-child(4) {
    text-align: center;
  }
  .daily-sheet td[data-title]::before {
    content: attr(data-title);
    font-size: 11px;
    color: var(--mid);
    display: block;
  }
  .daily-sheet td:nth-child(2)::before {
    content: '收款单 / 退款笔　';
    display: inline;
  }
  :global(.daily-closing .el-dialog__footer) {
    display: grid;
    grid-template-columns: auto 1fr 1fr;
    gap: 6px;
  }
  :global(.daily-closing .el-dialog__footer button) {
    padding-inline: 6px;
    font-size: 13px;
  }
  :global(.daily-closing .el-dialog__footer svg) {
    display: none;
  }
}
@media (max-width: 540px) {
  .cash-check label,
  .cash-check input {
    width: 100%;
  }
  header {
    padding: 14px;
  }
  header .end {
    text-align: left;
  }
  .daily-sheet {
    gap: 12px;
  }
  .cash-check {
    gap: 8px 14px;
  }
}
.scope,
.sign-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.handover {
  display: grid;
  gap: 10px;
  border-top: 1px solid var(--line);
  padding-top: 14px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.handover label {
  display: grid;
  gap: 6px;
}
.handover summary {
  cursor: pointer;
  padding: 10px 0;
  color: var(--teal);
}
.handover input {
  min-width: 0;
  width: 100%;
}
.saved-row {
  padding: 10px 0 0;
  border-top: 1px solid var(--line);
}
:global(.dr-night .daily-closing .daily-sheet header) {
  background: var(--mint);
}
@media print {
  .scope,
  .handover {
    display: none;
  }
  :global(body:has(.daily-closing) > #app),
  :global(body:has(.daily-closing) .el-overlay:not(:has(.daily-closing))) {
    display: none !important;
  }
  :global(.el-dialog.daily-closing) {
    max-width: 185mm !important;
    padding: 3mm !important;
  }
  .cash-check {
    display: none;
  }
  .print-count {
    display: block;
  }
  table th,
  table td {
    padding: 6px 4px;
    height: auto;
    font-size: 11px;
  }
  header {
    padding: 10px;
  }
}
</style>

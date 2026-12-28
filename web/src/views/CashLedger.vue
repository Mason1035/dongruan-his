<script setup lang="ts">
import { useGrid } from '../desk/grid'
import GridPick from '../desk/GridPick.vue'
import GridHead from '../desk/GridHead.vue'
import GridTools from '../desk/GridTools.vue'

import { computed, shallowRef, ref, watch } from 'vue'
import { useHis } from '../store'
import { channels, stamp } from '../payments'
import { csv, csvYuan, vid, money, time } from '../utils'
import { useRecords, usePages } from '../records'
import type { Receipt } from '../types'
import DayClosing from './DayClosing.vue'
import ListPager from './ListPager.vue'
const h = useHis()
const q = ref(''),
  method = ref('')
const { records, refresh, error, busy } = useRecords<Receipt>(() => '/receipts?day=' + h.day)
const closing = shallowRef<Receipt[]>()
const matching = computed(() =>
  records.value.filter(
    (r) =>
      (!method.value || method.value === r.payChannel) &&
      [
        vid(r.registerId),
        r.actor,
        r.method,
        r.tradeNo,
        r.bundleNo,
        r.gatewayNo,
        r.originalNo,
        r.realName,
        r.itemName,
        '#' + r.id,
      ]
        .join(' ')
        .toUpperCase()
        .includes(q.value.trim().toUpperCase()),
  ),
)
const net = computed(() => filtered.value.reduce((s, r) => s + r.amount, 0))
const { rows: filtered,grid,sort,descending,only,picked,visible }=useGrid('CashLedger-'+h.role,matching,{
  id: {label:'流水编号', value:r=>r.id},
  time: {label:'时间', value:r=>r.createdAt},
  name: {label:'患者 / 就诊号', value:r=>r.realName},
  item: {label:'收费项目', value:r=>r.itemName},
  method: {label:'模拟渠道', value:r=>channels[r.payChannel], optional:true},
  amount: {label:'金额', value:r=>r.amount},
  actor: {label:'经办人', value:r=>r.actor, optional:true}
},()=>[q.value,method.value,h.day])
const { page, pages, total, current, reset } = usePages(filtered)
watch([q,method,sort,descending,only], reset)
watch(() => h.paymentRevision, refresh)
watch(
  () => h.day,
  () => {
    q.value = method.value = ''
    closing.value = undefined
    reset()
  },
)
function exportLedger() {
  csv('东软云医疗-模拟对账-' + h.day, [
    [
      '交易时间',
      '就诊号',
      '商户单号',
      '合并付款单',
      '渠道流水',
      '原收款单',
      '模拟渠道',
      '摘要',
      '项目',
      '净额（元）',
      '经办人',
      '原收款人',
    ],
    ...filtered.value.map((r) => [
      stamp(r.createdAt),
      vid(r.registerId),
      r.tradeNo || '历史流水 ' + r.id,
      r.bundleNo || '',
      r.gatewayNo || '',
      r.originalNo || '',
      channels[r.payChannel],
      r.method,
      r.itemName,
      csvYuan(r.amount),
      r.actor,
      r.sourceActor || '',
    ]),
  ])
}
async function daily() {
  if (await refresh()) closing.value = records.value
}
</script>
<template>
  <div class="toolbar staff-toolbar-ledger">
    <label class="finder"
      ><I name="Search" /><input
        v-model="q"
        type="search"
        placeholder="就诊号、流水号或姓名"
        aria-label="检索收支流水"
    /></label>
    <select v-model="method" aria-label="模拟支付渠道">
      <option value="">全部渠道</option>
      <option v-for="(label, k) of channels" :key="k" :value="k">{{ label }}</option>
    </select>
    <GridTools  :grid="grid"><span>所选净额 {{money(picked.reduce((s,r)=>s+r.amount,0))}}</span></GridTools>
      <button class="secondary" :disabled="!filtered.length || !!error" @click="exportLedger">
      <I name="Download" :size="15" />导出对账单
    </button>
    <button class="primary" :disabled="busy" @click="daily">
      <I name="ReceiptText" :size="16" />日结核对
    </button>
    <span class="last muted ledger-net"
      >所列净收款 <b>{{ money(net) }}</b></span
    >
    <button class="icon-btn" aria-label="刷新记录" :disabled="busy" @click="refresh">
      <I name="RefreshCw" :size="16" />
    </button>
  </div>
  <p class="muted" style="font-size: 13px; line-height: 1.6; margin: 0 2px 12px" role="status">
    按收退款发生日核算。{{
      q.trim() || method
        ? '所列净额和导出包含全部筛选结果，日结不受当前筛选影响。'
        : '导出包含当日全部明细，日结可选择交班范围。'
    }}
  </p>
  <p v-if="error" class="warning" role="alert">{{ error }}</p>
  <div class="scroll" tabindex="0" role="region" aria-label="收支流水列表">
    <table :class="{'grid-fixed':grid.fixed}" class="grid-data staff-table staff-cashledger">
      <thead>
        <tr>
          <GridHead :grid="grid" field="id" label="流水编号" :page="current"/>
          <GridHead :grid="grid" field="time" label="时间"/>
          <GridHead :grid="grid" field="name" label="患者 / 就诊号"/>
          <GridHead :grid="grid" field="item" label="收费项目"/>
          <GridHead :grid="grid" field="method" label="模拟渠道"/>
          <GridHead :grid="grid" field="amount" label="金额"/>
          <GridHead :grid="grid" field="actor" label="经办人"/>
          <th class="end">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in current" :key="r.id" class="staff-card">
          <td class="cell-head" :title="r.tradeNo || ''"><GridPick  :grid="grid" :id="r.id" :label="'流水'+r.id"/>
            #{{ r.id }}<small v-if="r.tradeNo">尾号 {{ r.tradeNo.slice(-8) }}</small>
            <small v-if="r.bundleNo" :title="r.bundleNo">合并单 {{ r.bundleNo.slice(-8) }}</small>
          </td>
          <td data-label="时间">{{ time(r.createdAt) }}</td>
          <td data-label="患者 / 就诊号">
            <b>{{ r.realName }}</b
            ><small>{{ vid(r.registerId) }}</small>
          </td>
          <td class="cell-full" data-label="收费项目">
            {{ r.itemName }}<small>{{ r.method }}</small>
          </td>
          <td v-if="visible('method')" data-label="模拟渠道">{{ channels[r.payChannel] }}</td>
          <td class="cell-amount-top">
            <b :class="{ danger: r.amount < 0 }">{{ money(r.amount) }}</b>
          </td>
          <td v-if="visible('actor')" data-label="经办人">{{ r.actor }}</td>
          <td class="end cell-actions">
            <div class="actions">
              <button class="link" @click="h.view(r.registerId, 'fees')">明细</button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div class="empty" v-if="!error && !total">{{ busy ? '正在查询…' : '没有匹配的收支流水' }}</div>
  <ListPager v-model="page" :total="total" :pages="pages" />
  <DayClosing v-if="closing" :day="h.day" :receipts="closing" @close="closing = undefined" />
</template>
<style scoped>
td small {
  display: block;
  margin-left: 0;
}
.muted b {
  color: var(--teal-dark);
  font-size: 17px;
  margin-left: 4px;
  font-variant-numeric: tabular-nums;
}
</style>

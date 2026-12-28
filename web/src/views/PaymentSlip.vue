<script setup lang="ts">
import type { Paper, PaperRow } from '../paper'
import SavePdf from './SavePdf.vue' 
import { computed } from 'vue'
import { useHis } from '../store'
import { destinationHint } from '../destinations'
import type { Ticket } from '../types'
import { channels, stamp, type Trade } from '../payments'
import { arrivalHint, slotText } from '../appointments'
import { money, ticket, vid } from '../utils'
const p = defineProps<{ trade: Trade; paper?: Ticket; reg: boolean; reused: boolean }>()
const h = useHis()
const issued = computed(() => p.paper && (h.visit(p.paper.visit.id) || p.paper.visit))
const item = computed(() => h.workingOrders.find((o) => o.id === p.trade.orderId))
const doctor = computed(() => (p.paper ? h.doctor(p.paper.visit.doctorId) : undefined))
function receiptPaper(): Paper {
  const trade=p.trade, v=p.paper?.visit
  const rows:PaperRow[]=[]
  if (v) {
    rows.push(['就诊人',v.realName],['就诊时间',v.visitDay+'  '+slotText(v.slotCode)],
      ['就诊地点',[doctor.value?.department,doctor.value?.room].filter(Boolean).join('  ')],
      ['接诊医生',doctor.value?.name||'待确认'],['候诊号',ticket(v.queueNo)],
      ['挂号费',money(v.registrationFee)])
  }
  rows.push(['本次收款',trade.method+'  '+money(trade.amount)+'  ·  '+channels[trade.payChannel]+'（模拟）'],
    ['付款项目',trade.label],['支付时间',stamp(trade.createdAt)],['商户单号',trade.tradeNo])
  if(trade.gatewayNo)rows.push(['渠道流水',trade.gatewayNo])
  if(v) rows.push(['就诊提示','请在就诊当天查看就诊卡上的报到时间和地点。改约、退号后以就诊卡最新状态为准。'])
  return {title:v?'门诊挂号凭证':'门诊缴费凭证',subtitle:'就诊号  '+vid(v?.id||trade.registerId)+'    /    模拟支付成功',rows}
}
</script>
<template>
  <div v-if="paper" class="ticket-box">
    <span>东软云医疗 · 门诊凭证</span>
    <strong>{{ ticket(paper.visit.queueNo) }}</strong>
    <h2>{{ doctor?.department }}　{{ doctor?.room }}</h2>
    <p v-if="issued?.visitState === 'BOOKED'" class="slip-tip">{{ arrivalHint(issued) }}</p>
    <p v-else-if="issued?.visitState === 'WAITING'" class="slip-tip">已报到，请到诊室附近候诊，留意叫号。</p>
    <dl>
      <dt>患者</dt>
      <dd>{{ paper.visit.realName }}</dd>
      <dt>就诊日期</dt>
      <dd>{{ paper.visit.visitDay }} {{ slotText(paper.visit.slotCode) }}</dd>
      <dt>接诊医生</dt>
      <dd>{{ doctor?.name }}</dd>
      <dt>就诊号</dt>
      <dd>{{ vid(paper.visit.id) }}</dd>
      <template v-if="trade.method === '改约补差'"><dt>改约后挂号费</dt><dd>{{ money(paper.visit.registrationFee) }}</dd></template>
      <dt>{{ trade.method === '改约补差' ? '本次补差' : '挂号费' }}</dt>
      <dd>{{ money(trade.amount) }} · {{ channels[trade.payChannel] }}（模拟）</dd>
      <dt>就诊卡号</dt>
      <dd>{{ paper.visit.patientId }}</dd>
      <template v-if="paper.code"
        ><dt>取卡码</dt>
        <dd>{{ paper.code }}</dd></template
      >
    </dl>
  </div>
  <div v-else class="pay-result">
    <span class="pay-icon"><I name="CheckCircle2" :size="32" /></span>
    <p v-if="!reg">东软云医疗 · 门诊缴费凭证</p>
    <strong>{{ money(trade.amount) }}</strong>
    <h3>{{ trade.label }}</h3>
    <p v-if="trade.orderId === -1">{{ vid(trade.registerId) }} · 费用明细按项目列出，可分别核对。</p>
    <p v-else-if="!reg">{{ vid(trade.registerId) }} · 项目 #{{ trade.orderId }}</p>
    <p v-if="reg">已支付，正在领取挂号凭证</p>
    <p v-else>
      {{
        trade.orderId === -1
          ? '已合并结算，请按就诊卡上的各项指引办理。'
          : !item
            ? '已缴费，请在费用明细中核对缴费项目。'
            : '已缴费，' + destinationHint(item, h.board.services) + '。'
      }}
    </p>
  </div>
  <dl class="pay-details">
    <template v-if="!reg"
      ><dt>模拟渠道</dt>
      <dd>{{ channels[trade.payChannel] }}</dd></template
    >
    <dt>支付时间</dt>
    <dd>{{ stamp(trade.createdAt) }}</dd>
    <dt>商户单号</dt>
    <dd>{{ trade.tradeNo }}</dd>
    <dt>渠道流水</dt>
    <dd>{{ trade.gatewayNo }}</dd>
  </dl>
  <SavePdf v-if="!reg || paper" label="凭证" :paper="receiptPaper" />
  <p v-if="paper?.code" class="pin-tip">请保存就诊卡号和八位取卡码。取卡码只在此处显示一次。</p>
  <p v-else-if="paper && (reused || h.role === 'PATIENT')" class="pin-tip">
    本次预约已存入当前就诊卡，可在「就诊档案」中查看。
  </p>
</template>

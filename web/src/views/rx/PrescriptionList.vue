<script setup lang="ts">
import { computed } from 'vue'
import type { Item } from '../../types'
import { money, status } from '../../utils'
import { rxDecision } from './stages'

const props=defineProps<{visitId:number; items:Item[]; offline:boolean; busy:boolean}>()
type Target={visitId:number;itemId:number}
const emit=defineEmits<{view:[target:Target & {tab:'orders'}];pay:[target:Target]}>()
const orders=computed(()=>props.items
  .filter(o=>o.registerId===props.visitId && o.kind==='RX').sort((a,b)=>b.id-a.id))
function open(o:Item){
  if(!props.busy && !props.offline)emit('view',{visitId:props.visitId,itemId:o.id,tab:'orders'})
}
</script>

<template>
  <section class="rx-list" aria-label="本次就诊的处方">
    <p v-if="offline" role="status">处方进度待同步，暂不能缴费或确认取药。请联网刷新。</p>
    <div v-for="o in orders" :key="o.id" class="rx-entry">
      <button type="button" class="rx-info" :disabled="offline||busy" @click="open(o)">
        <b>{{o.itemName}} × {{o.quantity}}</b>
        <strong v-if="!offline" :class="{ready:o.rxStage==='READY',action:o.orderState==='UNPAID'||o.rxStage==='REJECTED'}">{{status(o)}}</strong>
        <span>处方 #{{o.id}} · {{money(o.unitPrice*o.quantity)}} <template v-if="!offline"> · 查看明细 ›</template></span>
        <span v-if="!offline && rxDecision(o)" class="rx-detail">{{rxDecision(o)}}</span>
        <span v-if="!offline && o.rxStage==='READY'" class="rx-detail">请携带就诊凭证到门诊药房核对领取。</span>
        <span v-else-if="!offline && o.rxStage==='REJECTED'" class="rx-detail">请查看驳回原因，联系原诊室，无需重复缴费。</span>
      </button>
      <button v-if="o.orderState==='UNPAID' && !offline" class="primary" :disabled="busy"
        @click="emit('pay',{visitId,itemId:o.id})">缴费 {{money(o.unitPrice*o.quantity)}}</button>
    </div>
  </section>
</template>
<style scoped>
.rx-list {display:grid;gap:8px;min-width:0;margin:10px 0}
.rx-entry {border:1px solid var(--line);border-radius:8px;padding:6px 12px;background:var(--card,#fff);min-width:0}
.rx-entry button {min-height:44px}
.rx-info {width:100%;display:flex;align-items:center;flex-wrap:wrap;gap:4px 12px;line-height:1.55;color:inherit;text-align:left;padding:6px 0}
.rx-info b {font-size:15px;flex:1 1 10em;overflow-wrap:anywhere;min-width:0}
.rx-info strong {color:#1d4ed8}
.rx-info strong.ready {color:#047857}
.rx-info strong.action {color:#92400e}
.rx-info span {flex-basis:100%;font-size:14px;color:var(--mid);overflow-wrap:anywhere}
.rx-info span.rx-detail{color:inherit}
.rx-entry button.primary {margin:4px 0;width:100%}
:global(html.dr-night .rx-list .rx-entry){background:#162a36;border-color:#385667}
:global(html.dr-night .rx-list .rx-info strong){color:#99c7ff}
:global(html.dr-night .rx-list .rx-info strong.action){color:#ffd495}
:global(html.dr-night .rx-list .rx-info strong.ready){color:#78e2be}
:global(html.care-large .rx-list .rx-info > *){font-size:18px}
</style>

<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {ElDialog} from 'element-plus'
import {useHis} from '../../store'
import {vid,confirm} from '../../utils'
import {type Item} from '../../types'
import {guardEdit} from '../../desk/workspace'
import {moment,type Alert,useResource} from './records'
const p=defineProps<{order?:Item;summary?:boolean}>()
const h=useHis(),doctor=h.role==='DOCTOR',show=ref(false),handling=ref<Record<number,string>>({}),message=ref(''),locked=ref(false)
const {rows,read,loading,error}=useResource<Alert[]>(()=>'/clinical/alerts',[])
const list=computed(()=>rows.value.filter(r=>!p.order||r.orderId===p.order.id&&r.visitId===p.order.registerId))
const pending=computed(()=>list.value.filter(r=>!r.closedAt).length)
guardEdit({scope:doctor?'cases':'tests',label:()=>'医技提醒',dirty:()=>!!message.value||Object.values(handling.value).some(Boolean)})
onMounted(()=>{if(!p.order)void read()})
watch(()=>h.data?.messages?.[0]?.id,()=>{if(!p.order&&!h.offline)void read()})
async function act(action:'issue'|'receive'|'close',r?:Alert){
  const line=r?.orderId||p.order?.id,id=r?.visitId||p.order?.registerId
  if(!line || !id || h.busy || h.offline || locked.value || loading.value)return
  const text=r?handling.value[line]?.trim()||'':message.value.trim()
  const label={issue:'通知接诊医生',receive:'签收提醒',close:'提交处理记录'}[action]
  const name=r?.patient||h.visit(id)?.realName||'请核对就诊单'
  locked.value=true
  try {
    if(!await confirm(name+' · '+vid(id)+' · '+(r?.item||p.order?.itemName)+' #'+line+'\n'+(text||r?.message||''),'核对医技交接',label)||h.offline)return
    if(await h.act('/clinical/visits/'+id+'/orders/'+line+'/alerts/'+action,{text},label+'成功')){
      message.value='';delete handling.value[line];show.value=false
    }
    await read()
  } finally {locked.value=false}
}
</script>
<template>
<template v-if="order">
  <button class="link" @click="show=true;read(true)" :disabled="h.offline">医技提醒</button>
  <ElDialog v-if="show" :model-value="true" append-to-body width="500px" title="重要结果交接" @close="show=false" :close-on-click-modal="false">
    <h3>{{h.visit(order.registerId)?.realName}}　{{order.itemName}} #{{order.id}}</h3>
    <p>{{vid(order.registerId)}} · {{order.report}}</p>
    <p class="warning" v-if="error">{{error}}</p>
    <p v-else-if="loading">正在核对交接状态…</p>
    <p v-else-if="list[0]" class="infobar">{{list[0].closedAt?'已处理':list[0].receivedAt?'已签收':'待签收'}}　{{list[0].message}}</p>
    <form v-else @submit.prevent="act('issue')" class="form">
      <label>通知内容<textarea required v-model="message" maxlength="500" rows="4" placeholder="由医技人员核对后发给接诊医生"/></label>
      <button class="primary" :disabled="locked||h.busy||!message.trim()||h.offline">通知接诊医生</button>
    </form>
  </ElDialog>
</template>
<details v-else class="alerts" :open="!!pending&&!summary">
  <summary>重要结果交接 · {{pending}} 项待处理 <small>含近 7 日处理记录</small></summary>
  <button class="link" :disabled="locked||loading" @click="read()">刷新提醒</button>
  <p v-if="error" class="warning">{{error}}</p>
  <p v-else-if="!list.length">{{loading?'载入中…':'暂无重要结果交接'}}</p>
  <section v-for="r in list" :key="r.orderId">
    <strong>{{r.patient}} · {{vid(r.visitId)}} · {{r.item}} #{{r.orderId}}</strong>
    <b :class="{urgent:!r.receivedAt}">{{r.closedAt?'已处理':r.receivedAt?'已签收':'待签收'}}</b>
    <p>{{r.message}}</p>
    <small>{{r.issuedBy}} · {{moment(r.issuedAt)}}<span v-if="r.receivedAt">　{{r.receivedBy}} 签收于 {{moment(r.receivedAt)}}</span></small>
    <p v-if="r.closedAt">{{moment(r.closedAt)}}　{{r.handling}}</p>
    <template v-if="doctor">
      <div class="buttonrow">
        <button class="link" @click="h.view(r.visitId,'orders',r.orderId)">查看就诊</button>
        <button v-if="!r.receivedAt" class="primary" @click="act('receive',r)" :disabled="!!error||locked||h.offline">签收提醒</button>
      </div>
      <form v-if="r.receivedBy===h.board.actor.account && !r.closedAt" class="form" @submit.prevent="act('close',r)">
        <label>处理记录<textarea required v-model="handling[r.orderId]" maxlength="500" rows="2"/></label>
        <button class="primary" :disabled="locked||!handling[r.orderId]?.trim()||h.offline||!!error">提交处理记录</button>
      </form>
    </template>
  </section>
</details>
</template>
<style scoped>
.alerts{padding:0 12px;background:var(--night-surface,#fff);border-radius:8px;line-height:1.75;margin-bottom:8px;overflow-wrap:anywhere}
.alerts summary{font-weight:600;cursor:pointer;line-height:40px}.alerts section{border-top:1px solid var(--line);padding:12px 0}
.alerts b{margin-left:12px;color:var(--teal-dark)}.alerts .urgent{color:var(--red,#b42318)}.alerts small{font-weight:400}
</style>

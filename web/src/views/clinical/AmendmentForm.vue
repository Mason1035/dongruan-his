<script setup lang="ts">
import {ref,computed} from 'vue'
import {ElDialog} from 'element-plus'
import {useHis} from '../../store'
import {confirm,vid} from '../../utils'
import {type Amendment,useResource,auditLabel,moment} from './records'
const p=defineProps<{visitId:number;orderId?:number;name:string;source:number}>()
const h=useHis(),show=ref(false),reason=ref(''),addition=ref(''),locked=ref(false)
const path=()=>'/clinical/visits/'+p.visitId+'/amendments'
const {rows,read,error,loading}=useResource<Amendment[]>(path,[])
const entries=computed(()=>rows.value.filter(r=>r.visitId===p.visitId && r.orderId===(p.orderId||0)))
const current=computed(()=>entries.value.find(r=>r.state!=='REJECTED'))
const title=computed(()=>p.name+' · '+vid(p.visitId)+(p.orderId?' · #'+p.orderId:''))
async function submit(){
  if(locked.value||loading.value||error.value||h.busy||h.offline)return
  const data={sourceRevision:p.source,version:current.value?.version||0,orderId:p.orderId||0,reason:reason.value.trim(),addition:addition.value.trim()}
  const address=path()
  locked.value=true
  try{
    if(!(await confirm(title.value+'\n'+data.addition,'提交更正审核','提交审核'))||address!==path()||!show.value||h.offline)return
    if(await h.act(address,data,'更正申请已提交，审核通过后追加展示')){
      reason.value='';addition.value=''
    }
    await read()
  } finally{locked.value=false}
}
async function close(){
  if(locked.value)return
  if((reason.value||addition.value)&&!await confirm('关闭将放弃未提交的更正。','放弃更正','放弃'))return
  show.value=false;reason.value='';addition.value=''
}
</script>
<template>
<button class="link" :disabled="h.offline" @click="show=true;read(true)">{{orderId?'报告更正':'申请病历更正'}}</button>
<ElDialog v-if="show" :model-value="true" append-to-body width="530px" title="更正与补记" :close-on-click-modal="false" :before-close="close">
  <h3>{{title}}</h3>
  <p class="hint">保留原文。审核通过后，患者和接诊医生可查看补记。</p>
  <p v-if="error" class="warning">{{error}} <button class="link" @click="read()">重新载入</button></p>
  <p v-else-if="loading">正在核对版本…</p>
  <form v-else-if="current?.state!=='PENDING'" class="form" @submit.prevent="submit">
    <label>更正原因<textarea v-model="reason" required rows="2" maxlength="300"/></label>
    <label>补记内容<textarea v-model="addition" required rows="4" maxlength="1000"/></label>
    <button class="primary" :disabled="!reason.trim()||!addition.trim()||locked||h.busy||h.offline">提交审核</button>
  </form>
  <div v-for="a of entries" :key="a.id" class="review-note">
    <strong>{{auditLabel[a.state]}} · 第 {{a.version}} 版</strong>　<small>{{moment(a.submittedAt)}} · {{a.submitter}}</small>
    <p>{{a.addition}}</p><small v-if="a.response">审核意见　{{a.response}}</small>
  </div>
</ElDialog>
</template>
<style scoped>.review-note{border-top:1px solid var(--line);padding:12px 0;overflow-wrap:anywhere;white-space:pre-wrap}.link{min-height:32px}</style>

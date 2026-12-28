<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {type Amendment,useResource,auditLabel,moment} from './records'
import {useHis} from '../../store'
import {confirm,vid} from '../../utils'
import {guardEdit} from '../../desk/workspace'
const h=useHis(),decision=ref<Record<number,string>>({}),filter=ref('PENDING'),locked=ref(false)
const {rows,loading,error,read}=useResource<Amendment[]>(()=>'/clinical/amendments',[])
const filtered=computed(()=>rows.value.filter(a=>!filter.value||a.state===filter.value))
guardEdit({scope:'corrections',dirty:()=>Object.values(decision.value).some(Boolean),label:()=>'更正审核意见'})
async function act(a:Amendment,approve:boolean){
  if(locked.value||h.offline||h.busy)return
  locked.value=true
  const response=decision.value[a.id]?.trim()
  try {
    const caption=approve?'通过并发布':'退回修改'
    if(!response||!await confirm(vid(a.visitId)+(a.orderId?' · 项目 #'+a.orderId:' · 门诊病历')+'\n'+a.addition+'\n审核意见　'+response,'确认'+caption,caption)||h.offline)return
    if(await h.act('/clinical/amendments/'+a.id+'/review',{approve,response},'审核结果已保存'))delete decision.value[a.id]
    await read()
  }finally{locked.value=false}
}
onMounted(()=>read())
</script>
<template>
<section class="panel corrections">
  <div class="buttonrow"><select v-model="filter" aria-label="审核状态">
    <option value="">全部状态</option><option v-for="(s,k) of auditLabel" :key="k" :value="k">{{s}} ({{rows.filter(x=>x.state===k).length}})</option>
  </select><small>待审优先，最多显示 100 条 · 原件与补记分别留存</small>
  <button class="secondary last" @click="read()" :disabled="loading||locked">刷新</button></div>
  <p class="warning" v-if="error">{{error}}</p><p class="empty" v-else-if="!filtered.length">{{loading?'载入中…':'当前没有匹配的更正申请'}}</p>
  <section v-for="a of filtered" :key="a.id" class="review">
    <h3>{{vid(a.visitId)}} · {{a.orderId?'报告 #'+a.orderId:'门诊病历'}} · {{auditLabel[a.state]}}</h3>
    <small>{{a.submitter}} 提交于 {{moment(a.submittedAt)}} · 原文第 {{a.sourceRevision}} 版</small>
    <div class="diff"><div><b>原文摘录</b><p>{{a.original||'—'}}</p></div><div><b>拟追加内容</b><p>{{a.addition}}</p></div></div>
    <p>更正原因　{{a.reason}}</p>
    <template v-if="a.state==='PENDING'">
      <p v-if="a.submitter===h.board.actor.account">请由其他授权工号审核。</p>
      <div v-else class="review-row">
        <label>审核意见<input maxlength="300" v-model="decision[a.id]" placeholder="必填，请说明审核结论"/></label>
        <button v-for="ok in [false,true]" :key="String(ok)" :class="ok?'primary':'secondary'" :disabled="!decision[a.id]?.trim() || h.offline || !!error || locked || h.busy" @click="act(a,ok)">{{ok?'通过并发布':'退回修改'}}</button>
      </div>
    </template>
    <p v-else>{{a.reviewer}} · {{moment(a.reviewedAt)}}　{{a.response}}</p>
  </section>
</section>
</template>
<style scoped>
.review{padding:16px 0;border-top:1px solid var(--line);line-height:1.75;white-space:pre-wrap;overflow-wrap:anywhere}
.diff,.review-row{display:flex;gap:12px;flex-wrap:wrap;margin-top:12px;align-items:end}.diff{align-items:stretch}
.diff div,.review-row label{flex:1 1 250px;min-width:0}.diff div{background:var(--paper);padding:12px;border-radius:6px}.review-row label{display:grid;gap:6px}
</style>

<script setup lang="ts">
import {computed,ref,watch,onMounted} from 'vue'
import {useHis} from '../../store'
import {confirm,vid,addDay} from '../../utils'
import {guardEdit} from '../../desk/workspace'
import {type Visit} from '../../types'
import {type Plan,useResource,moment} from './records'
const p=defineProps<{visit?:Visit}>()
const h=useHis(),patient=h.role==='PATIENT',input=ref(''),due=ref(''),editing=ref(0),version=ref(0),locked=ref(false)
const subject=h.board.actor.patientId
const {rows,read,error,loading}=useResource<Plan[]>(()=>'/clinical/plans',[])
const plans=computed(()=>rows.value.filter(r=>
  (patient?r.patientId===subject&&h.data?.actor.patientId===subject:r.doctorId===h.board.actor.doctorId)
  && (!p.visit||r.visitId===p.visit.id)))
const current=computed(()=>plans.value.find(r=>r.visitId===editing.value))
const stale=computed(()=>(current.value?.revision||0)!==version.value)
const pending=computed(()=>plans.value.filter(r=>patient?!r.replyAt:r.replyAt&&!r.responseAt).length)
const name=(r:Plan)=>patient?r.doctor+' · '+r.department:(h.visit(r.visitId)?.realName||'就诊卡 '+r.patientId)
guardEdit({scope:p.visit?'clinic':'cases',label:()=>'复诊随访',dirty:()=>!!editing.value&&!!input.value.trim()})
function open(r?:Plan){
  if(editing.value)return
  version.value=r?.revision||0
  editing.value=r?.visitId||p.visit?.id||0
  input.value=!patient&&!r?.replyAt?r?.plan||'':''
  due.value=r?.dueDate||addDay(h.today,7)
}
function reset(){input.value='';editing.value=0;version.value=0}
async function send(){
  const r=current.value,v=p.visit,id=editing.value,text=input.value.trim(),pid=r?.patientId||v?.patientId
  if(!text||!pid||h.busy||h.offline||stale.value||locked.value||!id)return
  const command=patient?'reply':r?.replyAt?'respond':'set'
  const button=patient?'提交随访反馈':command==='respond'?'发送医生回复':'保存随访计划'
  const body={text,patientId:pid,revision:version.value,dueDate:command==='set'?due.value:null}
  locked.value=true
  try{
    if(!await confirm((patient?h.board.actor.name:(v?.realName||r&&name(r)))+' · 卡号 '+pid+' · '+vid(id)+'\n'+(body.dueDate||'')+' '+text,'核对随访对象及内容',button))return
    if(stale.value||h.offline||id!==editing.value||patient&&h.board.actor.patientId!==pid)return
    if(await h.act('/clinical/visits/'+id+'/plans/'+command,body,button+'成功'))reset()
    await read()
  }finally{locked.value=false}
}
onMounted(()=>read())
watch(()=>h.data?.messages?.[0]?.id,()=>{if(!editing.value && !h.offline)void read()})
</script>
<template>
<section v-if="!patient||plans.length||error" class="plans" aria-label="复诊随访">
  <header><b>复诊随访</b><span v-if="pending">{{pending}} 项待回复</span><button class="link last" :disabled="loading||locked" @click="read()">刷新随访</button></header>
  <p v-if="error" class="warning">{{error}}</p>
  <p v-else-if="!plans.length&&!visit">{{loading?'正在读取…':'暂无随访记录'}}</p>
  <div v-for="r of plans" :key="r.visitId" class="follow">
    <strong>{{name(r)}} · {{r.dueDate}}</strong>
    <small>{{vid(r.visitId)}}　{{r.visitDay}} 就诊</small>
    <p>{{r.plan}}</p>
    <p v-if="r.replyAt">{{r.replyFrom==='FAMILY'?'家人代办':'患者反馈'}} · {{moment(r.replyAt)}}　{{r.reply}}</p>
    <p v-if="r.responseAt">医生回复 · {{moment(r.responseAt)}}　{{r.response}}</p>
    <small v-else-if="patient&&r.replyAt">已反馈，等待接诊医生回复。</small>
    <button v-else-if="!editing && (patient || r.replyAt || visit)" class="secondary" :disabled="h.offline || !!error" @click="open(r)">
      {{patient?'填写随访反馈':r.replyAt?'回复患者':'修改随访计划'}}
    </button>
  </div>
  <button v-if="visit && !editing && !plans.length && !loading" class="secondary" :disabled="h.offline || !!error" @click="open()">制定随访计划</button>
  <form v-if="editing" class="form" @submit.prevent="send">
    <small>{{vid(editing)}}　{{patient?'反馈将发送给接诊医生，请勿填写与就诊无关的信息。':'请先核对当前就诊人'}}</small>
    <label v-if="!patient&&!current?.replyAt">随访日期<input type="date" required v-model="due" :min="h.today" :max="addDay(h.today,365)"/></label>
    <label>{{patient?'随访反馈':current?.replyAt?'医生回复':'随访内容'}}<textarea v-model="input" rows="3" required maxlength="500"/></label>
    <p class="warning" v-if="stale">记录已变化，请取消并重新核对。</p>
    <div class="buttonrow"><button class="secondary" type="button" :disabled="locked" @click="reset">取消</button>
      <button class="primary" :disabled="stale||loading||h.offline||h.busy||locked||!!error||!input.trim()">{{patient?'提交随访反馈':current?.replyAt?'发送医生回复':'保存随访计划'}}</button></div>
  </form>
</section>
</template>
<style scoped>
.plans{margin:12px 0;line-height:1.7;overflow-wrap:anywhere}.plans header{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.plans header span{color:var(--teal-dark)}
.follow{border-block-start:1px solid var(--line);padding:10px 0}.follow small{display:block}.follow p{white-space:pre-line;margin:5px 0}
:global(.care-app .plans button){min-height:44px}.plans textarea{width:100%}
</style>

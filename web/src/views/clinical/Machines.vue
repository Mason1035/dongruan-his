<script setup lang="ts">
import {ref,watch} from 'vue'
import {ElDrawer} from 'element-plus'
import {useHis} from '../../store'
import {type Availability,type Device,useResource,moment} from './records'
import {addDay,confirm} from '../../utils'
import {guardEdit} from '../../desk/workspace'
const h=useHis(),day=ref(h.today),edit=ref<Device>(),dirty=ref(false)
const {rows,loading,error,read}=useResource<Availability>(()=>'/clinical/devices?day='+day.value,{devices:[],busy:[]})
guardEdit({scope:'machines',label:()=>'检查设备排班',dirty:()=>dirty.value})
const usage=(code:string)=>rows.value.busy.filter(r=>r.code===code)
function open(d?:Device){
  edit.value=d?{...d}:{code:'',name:'',room:'',briefing:'',minutes:20,openHour:8,closeHour:17,enabled:true,revision:0,serviceId:0}
  dirty.value=false
}
async function close(){
  if(h.busy||dirty.value&&!await confirm('尚未保存设备排班。','放弃编辑','放弃'))return
  edit.value=undefined;dirty.value=false
}
async function save(){
  const d=edit.value
  if(!d||h.busy||h.offline||!await confirm(d.code+' · '+d.name+' · '+d.room+'\n'+d.openHour+' 时至 '+d.closeHour+' 时，每次 '+d.minutes+' 分钟，'+(d.enabled?'开放预约':'停止预约')+'。','核对检查设备','保存'))return
  if(await h.act('/clinical/devices',d,'设备配置已保存','PUT')){edit.value=undefined;dirty.value=false}
  await read()
}
watch(day,()=>{if(day.value)void read(true)},{immediate:true})
</script>
<template>
<section class="panel devices">
  <div class="buttonrow"><label>预约日期　<input type="date" :min="h.today" :max="addDay(h.today,30)" v-model="day"/></label>
    <button class="secondary" :disabled="loading" @click="read()">刷新</button>
    <button class="primary last" :disabled="h.restricted('DEVICES')" @click="open()">新增检查设备</button></div>
  <p class="hint">日期仅用于查询占用。设备排班每天生效，存在未完成预约时不可更改。</p>
  <p class="warning" v-if="error">{{error}}</p>
  <p v-if="!rows.devices.length" class="empty">{{loading?'正在查看设备…':'暂无设备'}}</p>
  <div v-for="d of rows.devices" :key="d.code" class="machine">
    <div><strong>{{d.name}}</strong><small>{{d.code}} · {{d.room}}</small></div>
    <span>{{d.serviceId?h.board.services.find(s=>s.id===d.serviceId&&s.kind==='CHECK')?.name||'停用项目 #'+d.serviceId:'通用设备'}}</span>
    <span>{{d.openHour}} 时至 {{d.closeHour}} 时 · {{d.minutes}} 分钟</span>
    <b>{{d.enabled?'开放':'停用'}}</b>
    <button class="secondary" :disabled="h.restricted('DEVICES')" @click="open(d)">编辑排班</button>
    <details class="occupied"><summary>该日占用 {{usage(d.code).length}} 段</summary>
      <p v-for="s of usage(d.code)" :key="s.start">{{moment(s.start)}} 至 {{moment(s.end)}}</p>
      <p>{{d.briefing}}</p>
    </details>
  </div>
  <ElDrawer v-if="edit" :model-value="true" :before-close="close" append-to-body :title="edit.revision?'编辑设备排班':'新增检查设备'" size="min(440px, 100%)">
    <form class="form" @submit.prevent="save" @input="dirty=true" @change="dirty=true">
      <label>设备编号<input v-model.trim="edit.code" :disabled="!!edit.revision" required maxlength="20" minlength="2" pattern="[a-zA-Z0-9_\-]+"/></label>
      <label>设备名称<input v-model.trim="edit.name" required maxlength="48"/></label>
      <label>登记地点<input v-model.trim="edit.room" required maxlength="60"/></label>
      <label>可用项目<select v-model="edit.serviceId"><option :value="0">全部检查</option>
        <option v-for="s in h.board.services.filter(s=>s.kind==='CHECK')" :key="s.id" :value="s.id">{{s.name}}</option>
      </select></label>
      <label>开放起点（时）<input type="number" v-model.number="edit.openHour" min="0" max="23" required/></label>
      <label>开放终点（时）<input type="number" v-model.number="edit.closeHour" min="1" max="24" required/></label>
      <label>单次占用（分钟）<input type="number" min="5" max="120" step="5" v-model.number="edit.minutes" required/></label>
      <label>预约提示<textarea v-model="edit.briefing" maxlength="300"/></label>
      <label><input type="checkbox" v-model="edit.enabled"/> 开放预约</label>
      <button class="primary" :disabled="h.restricted('DEVICES')||h.busy||h.offline||!dirty">保存排班</button>
    </form>
  </ElDrawer>
</section>
</template>
<style scoped>
.machine{display:grid;grid-template-columns:1.5fr 1fr 1.4fr auto auto;align-items:center;gap:8px 20px;padding:16px 0;border-bottom:1px solid var(--line);overflow-wrap:anywhere}
.machine small{display:block}.machine b{color:var(--teal-dark)}.occupied{grid-column:1/-1}.occupied summary{cursor:pointer}
@media(max-width:890px){.machine{grid-template-columns:1fr 1fr}.machine button{min-height:44px}}
</style>

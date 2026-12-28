<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {guardEdit,type Jump} from '../../desk/workspace'
const props=defineProps<{jump?:Jump}>()
const emit=defineEmits<{consumed:[]}>()
const search=ref<HTMLInputElement>()
import {useHis} from '../../store'
import {api} from '../../api'
import {confirm, problem, ticket} from '../../utils'
import {dateTime,isReturning,labelVitals,type DeskLine} from './types'
const h=useHis()
const rows=ref<DeskLine[]>([]), loading=ref(true), failed=ref(false), last=ref('')
const query=ref(''), group=ref('全部'), department=ref(''), current=ref<number>()
const active=computed(()=>rows.value.find(row=>row.id===current.value))
const departments=computed(()=>[...new Set(h.board.doctors.map(d=>d.department))])
const names=['全部','待分诊','护理待办','回诊','已过号']
function include(row:DeskLine,key:string) {
  if(key==='待分诊')return !row.observation&&row.state!=='IN_VISIT'
  if(key==='护理待办')return row.tasks.some(t=>t.state==='OPEN')
  if(key==='回诊')return row.canReturn||isReturning(row.returnLine)
  if(key==='已过号')return row.state==='WAITING' && row.skippedCount>0
  return true
}
const candidates=computed(()=>rows.value.filter(r=>{
  const d=h.doctor(r.doctorId)
  return (!department.value || department.value===d?.department) &&
    [r.name,ticket(r.queueNo),r.patientId,r.id,d?.name,d?.room].join(' ').toLowerCase().includes(query.value.trim().toLowerCase())
}))
const filtered=computed(()=>candidates.value.filter(r=>include(r,group.value)))
const doctor=computed(()=>active.value&&h.doctor(active.value.doctorId))
const pending=computed(()=>h.offline||failed.value||h.busy||!navigator.onLine)
const spoken=(r:DeskLine)=>r.name+' · '+ticket(r.queueNo)+' · 卡号 '+r.patientId
let serial=0,timer=0
async function sync(manual=false) {
  if(document.hidden&&!manual)return
  const seq=++serial,session=h.sessionNumber
  try {
    const data=await api<DeskLine[]>('/nursing')
    if(seq!==serial||session!==h.sessionNumber)return
    rows.value=data;failed.value=false
    last.value=new Date().toLocaleTimeString('zh-CN',{hour12:false})
    if(current.value&&!active.value) {
      current.value=undefined
      reset()
    }
    if(!current.value&&initial){initial=false;chooseFirst()}
  } catch(e){ if(seq===serial) {failed.value=true;if(manual)problem(e)} }
  finally{if(seq===serial)loading.value=false}
}
let initial=true
function chooseFirst(){const row=filtered.value[0];if(row)setActive(row)}
function blank(){return {temperature:'',systolic:'',diastolic:'',pulse:'',oxygen:'',concern:''}}
const form=ref(blank()),revision=ref(0),outcome=ref<Record<number,string>>({})
const dirty=computed(()=>Object.values(form.value).some(Boolean)||Object.values(outcome.value).some(Boolean))
guardEdit({scope:'triage',dirty:()=>dirty.value,label:()=>active.value?'分诊 · '+spoken(active.value):'分诊'})
watch([query,department,group],()=>{
  if(!dirty.value&&!filtered.value.some(r=>r.id===current.value)){current.value=undefined;reset();chooseFirst()}
})
watch([()=>props.jump,loading],async([jump,loading])=>{
  if(!jump||loading||jump.key!=='triage')return
  if(!jump.id)search.value?.focus()
  else{
    const row=rows.value.find(r=>r.id===jump.id)
    if(row){query.value='';department.value='';group.value='全部';await choose(row)}
    else problem(new Error('分诊任务已更新，请刷新查看。'))
  }
  emit('consumed')
},{immediate:true})
function reset(){form.value=blank();outcome.value={};revision.value=active.value?.observation?.revision||0}
function setActive(row:DeskLine){current.value=row.id;reset()}
async function choose(row:DeskLine){
  if(h.busy||row.id===current.value)return
  if(dirty.value&&!await confirm(spoken(active.value!)+' 的未提交记录将被清空。','切换分诊患者','放弃并切换'))return
  if(rows.value.some(r=>r.id===row.id))setActive(row)
}
const conflict=computed(()=>revision.value!==(active.value?.observation?.revision||0))
async function act(row:DeskLine,action:string,rev:number,extras:Record<string,unknown>,caption:string,result:string) {
  if(pending.value||current.value!==row.id)return
  const d=h.doctor(row.doctorId)
  if(!await confirm(spoken(row)+'\n'+[d?.department,d?.room,d?.name].filter(Boolean).join(' · ')+'\n'+caption,'核对就诊人',result))return
  if(pending.value||row.id!==current.value||row.patientId!==active.value?.patientId)return
  const ok=await h.act('/nursing/'+row.id,{patientId:row.patientId,doctorId:row.doctorId,action,revision:rev,...extras},result+'成功')
  if(ok && row.id===current.value){
    if(action==='observe'){form.value=blank();revision.value=rev+1}
    if(action==='complete')delete outcome.value[Number(extras.taskId)]
  }
  await sync(true)
}
async function save(r:DeskLine) {
  if(!doctor.value?.room||conflict.value)return
  const values=Object.fromEntries(Object.entries(form.value).map(([k,v])=>[k,k==='concern'?v.trim():v===''?null:Number(v)]))
  if((values.systolic===null)!==(values.diastolic===null)){problem(new Error('请同时填写收缩压和舒张压'));return}
  await act(r,'observe',revision.value,{...values,text:doctor.value.room},'确认就诊诊室并保存本次测量。未测项目留空。','确认分诊')
}
function title(r:DeskLine) {
  if(r.returnLine?.state==='CALLED')return '回诊已叫号'
  if(isReturning(r.returnLine))return '回诊候诊'
  if(r.canReturn)return '可回诊'
  return r.state==='IN_VISIT'?'接诊中':r.state==='CALLED'?'已叫号':r.observation?'已分诊':'待分诊'
}
const alerts=computed(()=>active.value?.tasks.filter(t=>t.state==='OPEN')||[])
function leaving(e:BeforeUnloadEvent){if(dirty.value){e.preventDefault();e.returnValue=''}}
onMounted(()=>{sync();timer=window.setInterval(sync,8000);window.addEventListener('beforeunload',leaving)})
onBeforeUnmount(()=>{serial++;clearInterval(timer);window.removeEventListener('beforeunload',leaving)})
watch(()=>h.sessionNumber,()=>{serial++;rows.value=[];current.value=undefined;reset()})
</script>
<template>
  <div class="nursing">
    <div class="nr-controls">
      <label class="nr-search"><I name="Search" :size="17"/><input type="search" ref="search" v-model="query" placeholder="姓名、卡号、候诊号、诊室" aria-label="查找分诊患者"/></label>
      <select v-model="department" aria-label="分诊科室"><option value="">全部科室</option><option v-for="d in departments" :key="d">{{ d }}</option></select>
      <span class="muted last">{{h.today}}　{{last?last+' 更新':'正在读取'}}</span>
      <button type="button" class="secondary" :disabled="h.busy" @click="sync(true)"><I name="RefreshCw" :size="15"/>刷新</button>
    </div>
    <div class="nr-tabs" aria-label="分诊筛选">
      <button v-for="k in names" :key="k" @click="group=k" :aria-pressed="k===group">{{k}} <b>{{candidates.filter(r=>include(r,k)).length}}</b></button>
    </div>
    <div v-if="failed||h.offline" role="alert" class="warning">队列暂未同步，操作已暂停。请联网后刷新。</div>
    <div v-if="loading" class="empty">正在读取分诊队列…</div>
    <div v-else class="nr-split">
      <aside class="panel nr-list" aria-label="分诊队列">
        <div v-if="!filtered.length" class="empty">当前筛选下没有患者</div>
        <button v-for="r of filtered" :key="r.id" :aria-pressed="r.id===current" @click="choose(r)">
          <span class="nr-number">{{ticket(r.queueNo)}}</span>
          <span><b>{{r.name}}</b>　{{r.gender}} {{r.age}} 岁<small>{{h.doctor(r.doctorId)?.department}} · {{h.doctor(r.doctorId)?.room||'待核对'}}</small></span>
          <span class="nr-state">{{title(r)}}<small v-if="r.tasks.some(t=>t.state==='OPEN')">护理待办</small></span>
        </button>
      </aside>
      <div v-if="active" :key="active.id" class="panel nr-detail">
        <header><strong>{{active.name}}</strong><span>{{active.gender}} · {{active.age}} 岁</span><b>{{ticket(active.queueNo)}}</b> 就诊卡 {{active.patientId}}<span class="last">{{active.day}}</span></header>
        <p v-if="!filtered.some(r=>r.id===active?.id)" class="warning">当前患者已不在筛选结果中。请核对身份或重新选择。</p>
        <div class="nr-room"><I name="MapPin"/><strong>{{doctor?.room||'诊室待核对'}}</strong> {{doctor?.department}}　{{doctor?.name}}
          <button class="secondary last" v-if="active.canReturn" :disabled="pending" @click="act(active,'join',0,{},'患者已回到原诊区，无需重新收费。','回诊报到')">回诊报到</button>
          <button class="secondary last" v-if="active.state==='CALLED'" :disabled="pending || h.restricted('TRIAGE_SKIP')" @click="act(active,'requeue',active.skippedCount,{},'保留就诊号并排至队尾。','过号重排')">过号重排</button>
          <button class="secondary last" v-if="active.returnLine?.state==='CALLED'" :disabled="pending || h.restricted('TRIAGE_SKIP')" @click="act(active,'skip',active.returnLine.revision,{},'重新排到回诊队尾。','回诊过号')">回诊过号</button>
        </div>
        <p v-if="active.returnLine&&isReturning(active.returnLine)">回诊号 {{ticket(active.returnLine.number)}} · {{title(active)}}</p>
        <section v-if="alerts.length">
          <h3>待执行护理任务 · {{alerts.length}}</h3>
          <div v-for="task of alerts" :key="task.id" class="nr-task">
            <strong>{{task.content}}</strong> <small>{{task.creator}} · {{dateTime(task.createdAt)}}</small>
            <form @submit.prevent="act(active,'complete',task.revision,{taskId:task.id,text:outcome[task.id]},task.content,'确认执行')">
              <input required maxlength="260" v-model="outcome[task.id]" placeholder="记录本次实际执行情况" aria-label="执行情况"/>
              <button class="primary" :disabled="pending || !outcome[task.id]?.trim()">确认执行</button>
            </form>
          </div>
        </section>
        <section v-if="active.observation" class="nr-recent">
          <h3>最近一次分诊 <small>{{dateTime(active.observation.recordedAt)}} · {{active.observation.author}}</small></h3>
          {{labelVitals(active.observation)}}
          <p v-if="active.observation.concern" class="warning">{{active.observation.concern}} · {{active.observation.acknowledgedBy?'医生已阅':'待医生核对'}}</p>
        </section>
        <form @submit.prevent="save(active)" class="nr-vitals">
          <h3>{{active.observation?'追加记录':'分诊与生命体征'}}</h3>
          <div class="nr-form">
            <label>体温 <small>°C</small><input type="number" min="0.1" step="0.1" max="99.9" placeholder="未测" v-model="form.temperature"/></label>
            <label>收缩压 <small>mmHg</small><input type="number" min="0" max="999" placeholder="未测" v-model="form.systolic"/></label>
            <label>舒张压 <small>mmHg</small><input type="number" min="0" max="999" placeholder="未测" v-model="form.diastolic"/></label>
            <label>脉搏 <small>次/分</small><input type="number" min="0" max="999" placeholder="未测" v-model="form.pulse"/></label>
            <label>血氧 <small>%</small><input type="number" min="0" max="100" placeholder="未测" v-model="form.oxygen"/></label>
          </div>
          <label>向接诊医生上报情况（选填）<textarea v-model="form.concern" rows="2" maxlength="240" placeholder="填写需要医生核对的情况，提交后医生须确认已阅"/></label>
          <div v-if="conflict" class="warning">其他人员刚更新了分诊记录。<button type="button" class="link" @click="revision=active.observation?.revision||0">已核对最新记录</button></div>
          <footer><small>仅记录实测数据 · 新记录不会覆盖既往测量</small><button class="primary" :disabled="pending || conflict || !doctor?.room">确认分诊并保存</button></footer>
        </form>
        <details v-if="active.tasks.length"><summary>护理任务记录 · {{active.tasks.length}}</summary><p v-for="t in active.tasks" :key="t.id">{{t.content}} · {{t.state==='OPEN'?'待执行':t.state==='DONE'?'已执行':'已撤销'}} {{t.outcome}} {{t.executor}}</p></details>
      </div>
      <div v-else class="panel empty">请从分诊队列选择患者</div>
    </div>
  </div>
</template>
<style scoped>
.nursing{--blue:#1d4ed8;--teal:#0f766e;--border:var(--hair,#e2e8f0);color:var(--text,#172033);font-size:14px}
.nr-controls,.nr-tabs,.nr-room,header,footer,.nr-task form{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
.nr-search{position:relative;min-width:210px;width:min(360px,100%)}.nr-search :deep(svg){position:absolute;top:10px;left:10px;color:var(--muted)}
.nr-search input{padding-left:34px;width:100%}
.nr-controls select{min-width:140px;width:auto}
.nr-tabs{margin:12px 0;gap:4px}.nr-tabs button{border-radius:6px;padding:8px 12px;color:inherit;background:transparent}
.nr-tabs button[aria-pressed=true],.nr-list button[aria-pressed=true],.nr-room{background:#eff6ff;color:var(--blue)}
.nr-tabs b{font-variant-numeric:tabular-nums;font-size:12px;margin-left:4px}
.nr-split{display:grid;grid-template-columns:minmax(310px,32%) 1fr;align-items:start;gap:16px}
.nr-list,.nr-detail{min-width:0;overflow-wrap:anywhere;padding:0;border:1px solid var(--border);border-radius:10px}
.nr-list{max-height:calc(100dvh - 290px);overflow:auto}
.nr-list button{width:100%;padding:13px 10px;border-radius:0;display:grid;grid-template-columns:52px 1fr 64px;text-align:left;align-items:center;white-space:normal;background:transparent;color:inherit;border-bottom:1px solid var(--border);gap:8px}
.nr-list button:hover{box-shadow:inset 3px 0 #2563eb}.nr-list button[aria-pressed=true]{box-shadow:inset 3px 0 #2563eb}
.nr-number{font-weight:650;letter-spacing:.3px;font-variant-numeric:tabular-nums;color:var(--blue)}.nr-state{font-size:13px;text-align:right;color:var(--teal)}
.nr-list small{display:block;line-height:1.6}.nr-state small{color:#b45309}
.nr-detail{padding:16px 20px}header strong{font-size:20px}.nr-room{padding:12px;border-radius:8px;margin:12px 0 0}
section,.nr-vitals,details{border-top:1px solid var(--border);margin-top:16px;padding-top:16px}
h3{font-size:16px;margin:0 0 12px}small{font-size:12px;color:var(--muted);font-weight:400}
.nr-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(104px,1fr));gap:12px;margin:0 0 14px}
.nr-task input{flex:1;min-width:120px}.nr-task form{margin-top:8px}
.nr-vitals input,.nr-vitals textarea{display:block;width:100%;margin-top:6px}.nr-vitals footer{justify-content:space-between;margin-top:12px}summary{cursor:pointer}
:global(.dr-night .nursing){--blue:#a5c7ff;--teal:#62d9cd}
:global(.dr-night .nursing .nr-room),:global(.dr-night .nursing button[aria-pressed=true]){background:#143253}
@media(max-width:960px){.nr-split{grid-template-columns:1fr}.nr-list{max-height:216px}.nr-detail{padding:14px}.nr-controls .last{margin-left:0}.nursing button{min-height:44px}}
</style>

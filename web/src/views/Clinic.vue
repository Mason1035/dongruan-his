<script setup lang="ts">
import { computed, ref, watch, reactive, onActivated, onDeactivated, onBeforeUnmount } from 'vue'
import { useHis } from '../store'
import { ticket, vid, states, time, status, matches } from '../utils'
import { api } from '../api'
import ClinicalProgress from './ClinicalProgress.vue'
import ChartContext from '../desk/ChartContext.vue'
import PanelDivider from '../desk/PanelDivider.vue'
import TabRail from '../desk/TabRail.vue'
import { swap, useTabs, type Jump } from '../desk/workspace'
import { isReturning } from './nursing/types'
import { confirm } from '../utils'
import Encounter from './Encounter.vue'
import '../css/clinic.css'
import type { Visit, Detail } from '../types'
const props = defineProps<{ jump?: Jump }>()
const emit = defineEmits<{consumed:[]}>()
const h = useHis()
const width=ref(272)
const suspended=ref(false)
const clicked=ref(false)
const doctorDesk = computed(()=>h.role==='DOCTOR')
const open=ref<string[]>([]), pinned=ref<string[]>([])
const editors=reactive(new Map<string,{tab:string; patient:number;dirty:boolean}>())
const { tabs, latest, add, remove }=useTabs(open,pinned,key=>{
  const patient=h.visit(Number(key))
  const cached=editors.get(key)
  if (!patient || !groups.some(([k])=>include(patient,k)) ||
      (cached && cached.patient!==patient.patientId) ||
      (doctorDesk.value && h.board?.actor.doctorId!==patient.doctorId)) return
  return {key,label:patient.realName,hint:ticket(patient.queueNo)+' · '+vid(patient.id),icon:'CircleUserRound',dirty:cached?.dirty}
})
const room = ref(0),
  group = ref('active'),
  selectedId = ref(0),
  q = ref('')
const detail = ref<Detail>(),
  loading = ref(false),
  failed = ref(false)
const groups = [
  ['active', '候诊'],
  ['return', '回诊'],
  ['IN_VISIT', '接诊中'],
  ['FINISHED', '已结诊'],
] as const
const list = computed(() =>
  h.workingVisits.filter((v) => (!room.value || v.doctorId === room.value) && matches(v, q.value)),
)
function include(v: Visit, k: string) {
  if(k==='return')return v.visitState==='IN_VISIT' && isReturning(v.returnLine)
  if(k==='IN_VISIT')return v.visitState==='IN_VISIT' && !isReturning(v.returnLine)
  return k === 'active' ? ['WAITING', 'CALLED'].includes(v.visitState) : k === v.visitState
}
const rows = computed(() => {
  const visible = list.value.filter((v) => include(v, group.value))
  if(group.value==='return')return visible.sort((a,b)=>Number(b.returnLine?.state==='CALLED')-Number(a.returnLine?.state==='CALLED')||(a.returnLine?.position||0)-(b.returnLine?.position||0))
  return group.value === 'active'
    ? visible.sort(
        (a, b) =>
          Number(b.visitState === 'CALLED') - Number(a.visitState === 'CALLED') || a.queueRank - b.queueRank,
      )
    : visible.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
})
const selected = computed(() => selectedId.value ? rows.value.find(v=>v.id===selectedId.value) : rows.value[0])
const current = computed(()=>selected.value ? String(selected.value.id):'')
const editingKey = computed(()=>clicked.value && current.value && editors.has(current.value) &&
  tabs.value.some(t=>t.key===current.value) ? current.value:'')
function pick(v:Visit) {
  selectedId.value=v.id
  clicked.value=true
  add(String(v.id))
}
function go(key:string) {
  if(h.busy) return
  const patient=h.visit(Number(key))
  if(!patient) return
  const target=groups.find(([k])=>include(patient,k))
  if(!target) return
  if (!matches(patient,q.value)) q.value=''
  if (room.value && room.value!==patient.doctorId) room.value=0
  group.value=target[0]
  pick(patient)
}
function clear(keys:string[]){
  keys.forEach(k=>editors.delete(k))
  remove(keys)
}
async function close(keys:string[]){
  if (h.busy) return
  const discarded=keys.filter(k=>editors.get(k)?.dirty && !pinned.value.includes(k))
    .map(k=>tabs.value.find(t=>t.key===k)).filter(t=>!!t)
  if (discarded.length && !(await confirm(discarded.map(t=>t.label+' · '+t.hint).join('、')+
    ' 有未提交的内容。仅保留已同步的病历草稿，其他输入将丢失。','关闭患者标签','确认关闭'))) return
  const active=keys.includes(current.value)
  clear(keys.filter(k=>!pinned.value.includes(k)))
  if(active) {
    clicked.value=false
    const next=tabs.value.at(-1)
    if(next) go(next.key)
  }
}
function view(id:number,tab='orders'){
  if(!doctorDesk.value) {h.view(id,tab);return}
  const patient=h.visit(id)
  if(!patient || patient.doctorId!==h.board.actor.doctorId || h.busy || h.offline) return
  const key=String(id)
  if (!editors.has(key)) editors.set(key,{tab,patient:patient.patientId,dirty:false})
  go(key)
}
function dismiss(key:string) {
  editors.delete(key)
  if(key===current.value) clicked.value=false
}
function update(key:string,state:boolean){
  const item=editors.get(key)
  if(item) item.dirty=state
}
watch(()=>props.jump,jump=>{
  if(jump?.id) {
    go(String(jump.id))
    emit('consumed')
  }
},{immediate:true,flush:'post'})
const doctor = computed(() => (selected.value ? h.doctor(selected.value.doctorId) : undefined))
const waiting = computed(() => selected.value && include(selected.value, 'active'))
const callNext = computed(() => {
  if (h.day !== h.today) return
  const busyRooms = new Set(h.workingVisits.filter((v) => v.visitState === 'CALLED'||v.returnLine?.state==='CALLED').map((v) => v.doctorId))
  return list.value
    .filter((v) => (group.value==='return'?v.returnLine?.state==='WAITING':v.visitState==='WAITING') && !busyRooms.has(v.doctorId))
    .sort((a, b) => group.value==='return'?(a.returnLine?.position||0)-(b.returnLine?.position||0):a.queueRank - b.queueRank)[0]
})
const occupied = computed(
  () =>
    selected.value?.visitState === 'WAITING' &&
    h.workingVisits.find((v) => v.doctorId === selected.value!.doctorId && (v.visitState === 'CALLED'||v.returnLine?.state==='CALLED')),
)
const items = computed(() => h.workingOrders.filter((o) => o.registerId === selected.value?.id))
const outstanding = computed(
  () => items.value.filter((o) => o.orderState === 'PAID' || o.orderState === 'UNPAID').length,
)
function elapsed(v: Visit) {
  if (v.visitDay !== h.day) return v.visitDay.slice(5) + ' 续诊'
  if (v.visitDay !== h.today || v.visitState !== 'WAITING') return time(v.updatedAt)
  const start = new Date((v.checkedInAt || v.arrivedAt) + '+08:00')
  if (!v.checkedInAt && v.arrivedAt.slice(0, 10) !== v.visitDay) return '预约'
  let t = Math.max(0, Math.floor((Date.now() - start.getTime()) / 60000))
  return t === 0 ? '刚刚' : t + ' 分钟'
}
let seq = 0
async function load() {
  if(suspended.value || editingKey.value || h.offline) return
  const id = selected.value?.id,
    n = ++seq
  if (!id) {
    detail.value = undefined
    loading.value = false
    return
  }
  if (detail.value?.visit.id !== id) {
    loading.value = true
    detail.value = undefined
  }
  failed.value = false
  try {
    const result = await api<Detail>('/visits/' + id)
    if (n === seq && selected.value?.id === id) {
      if (result.visit.id !== id || result.visit.patientId !== selected.value.patientId ||
          result.visit.doctorId !== selected.value.doctorId) throw new Error('就诊状态已变更')
      detail.value = result
    }
  } catch {
    if (n === seq) {
      detail.value = undefined
      failed.value = true
    }
  } finally {
    if (n === seq) loading.value = false
  }
}
watch(
  [() => selected.value?.id, () => selected.value?.updatedAt, () => h.detailId, () => h.board, editingKey, suspended, ()=>h.offline],
  () => {
    if (suspended.value || h.offline || editingKey.value) {
      seq++
      detail.value=undefined
    } else if (!h.detailId) void load()
  },
  { immediate: true },
)
watch([room,group,q,()=>h.day],()=>{
  selectedId.value=0
  clicked.value=false
},{flush:'sync'})
watch(()=>[h.board,selectedId.value],()=>{
  const visit=h.visit(selectedId.value)
  if(!visit || !clicked.value) return
  const target=groups.find(([k])=>include(visit,k))
  if(target && target[0]!==group.value) go(String(visit.id))
})
onActivated(()=>{suspended.value=false})
onDeactivated(()=>{suspended.value=true})
onBeforeUnmount(()=>{seq++})
async function revisit(v:Visit,action:'call'|'skip'|'resume') {
  if(!v.returnLine || !isReturning(v.returnLine)||h.busy||h.offline)return
  const label=action==='skip'?'回诊过号':action==='call'?'回诊叫号':'继续接诊'
  const target=v.realName+' · '+ticket(v.returnLine.number)+' · '+(h.doctor(v.doctorId)?.room||'请核对诊室')
  if(!await confirm(target+'，确定'+label+'？',label,'确认'))return
  if(h.offline||h.busy||h.visit(v.id)?.returnLine?.revision!==v.returnLine.revision)return
  const ok=await h.act('/nursing/'+v.id,{action,patientId:v.patientId,doctorId:v.doctorId,revision:v.returnLine.revision},label+'成功')
  if(ok&&!suspended.value) { if(action==='resume')view(v.id,'orders');else go(String(v.id)) }
}
async function step(v: Visit, action: string) {
  if (h.busy || h.offline) return
  const previous=current.value
  if (await h.transition(v,action,!doctorDesk.value)) {
    if(suspended.value || (previous!==current.value && current.value && clicked.value)) return
    if (doctorDesk.value && action==='start') view(v.id,'note')
    else go(String(v.id))
  }
}
</script>
<template>
  <section class="clinic" :style="{'--queue-width':width+'px'}">
    <div class="clinic-body">
      <section class="panel roster" aria-label="诊室患者">
        <div class="room-toolbar">
          <div class="row queue-title">
            <h3>就诊队列</h3>
            <small v-if="h.role==='DOCTOR'" class="last">{{h.board.actor.unit}} · {{h.board.actor.name}}</small>
          </div>
      <label class="finder"
        ><I name="Search" :size="16" /><input
          type="search"
          placeholder="姓名、候诊号或就诊号"
          aria-label="搜索诊室患者"
          v-model.trim="q"
      /></label>
      <select v-if="h.role!=='DOCTOR'" v-model.number="room" aria-label="选择诊室">
        <option :value="0">全部诊室</option>
        <option v-for="d of h.board.doctors" :key="d.id" :value="d.id">
          {{ d.department }} · {{ d.room.slice(-3) }} · {{ d.name }}
        </option>
      </select>
      <button
        v-if="h.day === h.today"
        class="primary last"
        :disabled="h.busy || h.offline || !callNext"
        @click="callNext && (group==='return'?revisit(callNext,'call'):step(callNext, 'call'))" 
      >
        <I name="Megaphone" :size="17" />{{group==='return'?'呼叫下一位回诊':'呼叫下一位'}}<span v-if="callNext">{{ ticket(callNext.returnLine?.number||callNext.queueNo) }}</span>
      </button>
    </div>

        <div class="tabs clinic-groups">
          <button
            v-for="[k, label] of groups"
            :key="k"
            :aria-pressed="group === k"
            :class="{ on: group === k }"
            @click="group = k"
          >
            {{ label }}<small>{{ list.filter((v) => include(v, k)).length }}</small>
          </button>
        </div>
        <div class="roster-list">
          <button
            v-for="v of rows"
            :key="v.id"
            :class="{ chosen: selected?.id === v.id }"
            :aria-pressed="selected?.id===v.id"
            :disabled="h.busy"
            @click="pick(v)"
          >
            <span
              ><b>{{ ticket(v.returnLine?.number||v.queueNo) }}</b
              ><strong>{{ v.realName }}</strong
              ><span v-if="v.returnLine?.state==='CALLED'" class="tag CALLED">回诊已叫</span><span v-else-if="v.visitState === 'CALLED'" class="tag CALLED">已叫号</span
              ><time class="last">{{ elapsed(v) }}</time></span
            >
            <small
              >{{ v.gender }} · {{ v.age }} 岁　{{ vid(v.id) }}
              <span v-if="!doctorDesk"> · {{ h.doctor(v.doctorId)?.name }}</span>
              <span v-if="v.skippedCount && v.visitState==='WAITING'" class="requeued">过号重排</span>
              <span v-if="editors.get(String(v.id))?.dirty" class="requeued">未提交</span></small
            >
          </button>
          <p class="empty" v-if="!rows.length"><I name="UsersRound" :size="28" />{{q?'未找到匹配患者':'该队列暂无患者'}}<button v-if="q" class="link" @click="q=''">清除搜索</button></p>
        </div>
      </section>
      <PanelDivider v-model="width" label="调整就诊队列宽度" :min="248" :max="380" :initial="272" preference="dr-clinic-queue-width" />
      <div class="clinical-desk">
        <TabRail v-if="tabs.length || latest" label="患者标签" :tabs="tabs" :latest="latest"
          :current="tabs.some(t=>t.key===current) && clicked ? current : ''" allow-empty @pin="pinned=swap(pinned,$event)" @go="go" @close="close">
          <span v-if="!clicked && selected" class="rail-snapshot">预览 · {{selected.realName}}　{{vid(selected.id)}}</span>
        </TabRail>
        <template v-for="[key,editor] in editors" :key="key">
          <KeepAlive>
            <Encounter v-if="editingKey===key" :dock-id="Number(key)" :initial-tab="editor.tab"
              @dismiss="dismiss(key)" @modified="update(key,$event)" />
          </KeepAlive>
        </template>
      <section class="panel consultation" v-if="selected && doctor && !editingKey" :key="selected.id">
        <div class="summary-sheet">
        <div class="consult-meta">
          <div class="row">
            <span class="ticket">{{ ticket(selected.queueNo) }}</span>
            <h2>{{ selected.realName }}</h2>
            <small>{{ selected.gender }} · {{ selected.age }} 岁</small
            ><span class="tag last" :class="selected.visitState">{{ states[selected.visitState] }}</span>
          </div>
          <p>
            <strong v-if="selected.visitDay !== h.day">{{ selected.visitDay }} 续诊　</strong
            >{{ doctor.department }}　{{ doctor.name }}　{{ doctor.room }}
          </p>
          <small
            >{{ vid(selected.id) }}　就诊卡号 {{ selected.patientId }}　挂号于
            {{ selected.arrivedAt.replace('T', ' ').slice(0, 16) }}</small
          >
          <div class="buttonrow">
            <template v-if="isReturning(selected.returnLine)">
              <strong>回诊 {{ticket(selected.returnLine!.number)}}</strong>
              <button class="secondary" :disabled="h.busy||h.offline" @click="revisit(selected,'call')">{{selected.returnLine?.state==='CALLED'?'再次呼叫回诊':'回诊叫号'}}</button>
              <button v-if="selected.returnLine?.state==='CALLED'" class="link" :disabled="h.busy||h.offline" @click="revisit(selected,'skip')">回诊过号</button>
              <button class="primary" :disabled="h.busy||h.offline" @click="revisit(selected,'resume')">确认回诊接诊</button>
            </template>
            <template v-else-if="waiting && h.day === h.today">
              <button
                v-if="h.day === h.today"
                class="secondary"
                :disabled="!!occupied || h.busy || h.offline"
                @click="step(selected, 'call')"
              >
                <I name="Megaphone" :size="16" />{{ selected.visitState === 'CALLED' ? '再次叫号' : '叫号' }}
              </button>
              <button
                v-if="selected.visitState === 'CALLED'"
                class="secondary"
                :disabled="h.busy"
                @click="step(selected, 'skip')"
              >
                过号
              </button>
              <button class="primary" :disabled="h.busy || h.offline" @click="step(selected, 'start')">
                <I name="Stethoscope" :size="16" />开始接诊
              </button>
            </template>
            <button class="primary" v-else-if="!waiting" @click="view(selected.id, 'note')">
              <I name="FileText" :size="16" />{{
                selected.visitState === 'IN_VISIT' ? '继续接诊' : '查看病历'
              }}
            </button>
            <button class="link last" @click="view(selected.id, 'history')">
              既往就诊<I name="ChevronRight" :size="15" />
            </button>
          </div>
          <p v-if="occupied" class="muted">
            本诊室正在呼叫 {{ ticket(occupied.queueNo) }}，接诊或过号后可叫下一位。
          </p>
        </div>
        <div class="chart-detail">

          <p v-if="h.offline && h.role === 'DOCTOR'" class="warning">连接已断开，病情与历史病历待重新同步。</p>
          <div class="row">
            <h3><I name="NotepadText" :size="18"/> 本次病历</h3>
            <small v-if="detail?.note" class="last">第 {{ detail.note.revision }} 版</small>
          </div>
          <button v-if="detail?.draft?.complaint != null" class="link" @click="view(selected.id, 'note')">
            <I name="FileText" :size="16" />继续编辑草稿 · {{ time(detail.draft.updatedAt) }}
          </button>
          <p v-if="failed" class="warning">
            病历加载失败 <button class="link" @click="load">重新加载</button>
          </p>
          <p v-else-if="loading" class="muted">正在加载病历…</p>
          <dl v-else-if="detail?.note">
            <template
              v-for="[label, value] in [
                ['主诉', detail.note.complaint],
                ['现病史', detail.note.history],
                ['过敏史', detail.note.allergy],
                ['诊断', detail.note.diagnosis],
                ['处理意见', detail.note.advice],
              ]"
              :key="label"
              ><dt>{{ label }}</dt>
              <dd>{{ value || '未填写' }}</dd></template
            >
          </dl>
          <p v-else class="muted">
            {{ waiting ? '接诊后可录入主诉、现病史和诊断。' : '尚未填写本次病历。' }}
          </p>
          <div class="row">
            <h3><I name="ClipboardList" :size="18"/> 检查与处方</h3>
            <small v-if="outstanding">待处理 {{ outstanding }} 项</small
            ><button v-if="!waiting" class="link last" @click="view(selected.id)">
              项目与报告 <I name="ChevronRight" :size="15" />
            </button>
          </div>
          <p class="muted" v-if="!items.length">本次就诊尚未开立项目。</p>
          <article v-for="o of items" :key="o.id">
            <div class="row">
              <b>{{ o.itemName }} × {{ o.quantity }}</b
              ><span class="tag last" :class="o.orderState">{{ status(o) }}</span>
            </div>
            <ClinicalProgress :order="o" compact />
            <p v-if="o.report">{{ o.report }}</p>
            <button v-if="o.document?.readings?.length" class="link" @click="view(selected.id, 'orders')">
              {{ o.document.readings.length }} 项指标 ·
              {{ o.document.readings.filter((row) => row.flag !== 'NORMAL').length }} 项超出参考范围
            </button>
            <p v-if="o.document?.decision">
              {{ o.document.decision === 'REJECTED' ? '审方驳回' : '退药' }} · {{ o.document.reason }}
            </p>
          </article>
        </div>
        </div>
        <ChartContext v-if="doctorDesk && !h.offline && detail && detail.visit.id===selected.id && detail.visit.patientId===selected.patientId"
          :record="detail" @go="view(selected.id,$event)" />
      </section>
      <div v-else-if="!editingKey" class="panel empty no-selection">
        <I name="Stethoscope" :size="32" />
        <span>{{selectedId?'原就诊已离开该队列，请重新选择患者':q?'当前队列未找到匹配患者':'请选择患者查看就诊信息'}}</span>
        <button class="link" v-if="q" @click="q=''">清除搜索</button>
        <button class="link" v-else-if="!rows.length && list.some(v=>v.visitState==='IN_VISIT')" @click="group='IN_VISIT'">查看接诊中患者</button>
      </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.clinic .roster .tabs.clinic-groups{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:2px;overflow:visible}
.clinic .roster .tabs.clinic-groups button{padding:6px 1px;min-width:0;white-space:normal;display:flex;align-items:center;flex-direction:column;gap:1px;line-height:1.4}
.clinic .roster .tabs.clinic-groups small{margin:0}
</style>

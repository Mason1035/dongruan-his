<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { api } from '../api'
import { assistantBase } from '../assistant'
import { useHis } from '../store'
import AssistantEvaluation from './AssistantEvaluation.vue'

interface Counts {
  topic: string
  questions: number
  helpful: number
  unclear: number
  incomplete: number
  unrelated: number
  other: number
  elapsedMs: number
}
interface Summary {
  first: string
  last: string
  buckets: Array<Counts & { outcome: 'HIT'|'MISS'|'DIRECTORY' }>
  models: Array<{ name:string; calls:number; adopted:number; elapsedMs:number }>
}

const h=useHis()
const days=ref(7)
const result=ref<Summary>()
const error=ref('')
const loading=ref(false)
let version=0
async function load(){
  if(h.offline) { error.value='连接中断，请联网后刷新。'; return }
  const request=++version
  result.value=undefined
  loading.value=true
  error.value=''
  try {
    const data=await api<Summary>(assistantBase+'insights?days='+days.value)
    if(request===version) result.value=data
  } catch(e){ if(request===version) error.value=(e as Error).message }
  finally { if(request===version) loading.value=false }
}
watch(days,load,{immediate:true})
onBeforeUnmount(()=>{version++})
function zero(topic='全部'){
  return {topic,questions:0,helpful:0,unclear:0,incomplete:0,unrelated:0,other:0,elapsedMs:0,hit:0,miss:0,unresolved:0}
}
const totals=computed(()=>{
  const byTopic=new Map<string, ReturnType<typeof zero>>()
  const sum=zero()
  for(const row of result.value?.buckets ?? []){
    const item=byTopic.get(row.topic) || zero(row.topic)
    byTopic.set(row.topic,item)
    for(const to of [sum,item]){
      for(const field of ['questions','helpful','unclear','incomplete','unrelated','other','elapsedMs'] as const)
        to[field]+=row[field]
      if(row.outcome==='HIT') to.hit+=row.questions
      if(row.outcome==='MISS') to.miss+=row.questions
      // Count a missed question at most once, even if it also has negative feedback.
      to.unresolved+=row.outcome==='MISS' ? row.questions : negative(row)
    }
  }
  return {...sum, topics:[...byTopic.values()].sort((a,b)=>b.unresolved-a.unresolved||b.questions-a.questions)}
})
function negative(c:Counts){return c.unclear+c.incomplete+c.unrelated+c.other}
const pct=(v:number,base:number)=>base ? (v*100/base).toFixed(1)+'%' : '—'
const latency=(v:number,base:number)=>base ? Math.round(v/base)+' ms' : '—'
</script>
<template>
  <section class="panel ai-card signals" aria-label="助手运行分析" :aria-busy="loading">
    <header class="ai-line">
      <h2>问答质量</h2>
      <div class="range">
        <select aria-label="问答统计范围" v-model.number="days" :disabled="loading||h.offline">
          <option v-for="n in [1,7,30,90]" :key="n" :value="n">{{n===1?'今天':'近 '+n+' 天'}}</option>
        </select>
        <button class="link" @click="load" :disabled="loading||h.offline">刷新</button>
      </div>
    </header>
    <p v-if="loading" role="status">正在汇总问答…</p>
    <p v-if="error" role="alert" class="ai-warn">{{error}}</p>
    <template v-if="result">
      <small>{{result.first}} 至 {{result.last}} · 按服务主题汇总，不保存提问原文和就诊人。</small>
      <dl>
        <div><dt>服务问答</dt><dd>{{totals.questions}}</dd><small>平均 {{latency(totals.elapsedMs,totals.questions)}}</small></div>
        <div><dt>知识首条可用</dt><dd>{{pct(totals.hit,totals.hit+totals.miss)}}</dd><small>{{totals.hit}} 次命中 / {{totals.hit+totals.miss}} 次检索</small></div>
        <div><dt>待完善</dt><dd>{{totals.unresolved}}</dd><small>未命中或反馈没解决</small></div>
        <div><dt>有帮助</dt><dd>{{pct(totals.helpful,totals.helpful+negative(totals))}}</dd><small>{{totals.helpful}} 票 / {{totals.helpful+negative(totals)}} 次反馈</small></div>
      </dl>
      <h3>按主题查看</h3>
      <div v-if="totals.topics.length" class="topics">
        <details v-for="row in totals.topics" :key="row.topic">
          <summary>
            <b>{{row.topic}}</b> · {{row.questions}} 次
            <span :class="{'needs-work':row.unresolved}">待完善 {{row.unresolved}}</span>
          </summary>
          <p>检索命中 {{row.hit}} 次，未命中 {{row.miss}} 次，实时查询与其他提示 {{row.questions-row.hit-row.miss}} 次。</p>
          <p>有帮助 {{row.helpful}} 票，没看懂 {{row.unclear}} 票，缺少步骤 {{row.incomplete}} 票，答非所问 {{row.unrelated}} 票，其他 {{row.other}} 票。</p>
        </details>
      </div>
      <p v-else>该时段尚未收到服务提问。</p>
      <small>命中率只统计有无知识依据，准确性可用下方评测复核。待完善按回答去重。实时查号和路线不计入检索分母，试问、本机进度和安全提示不计入服务问答。</small>
      <h3>模型调用</h3>
      <div v-for="m in result.models" :key="m.name" class="model">
        <b>{{m.name}}</b>
        <p>发起 {{m.calls}} 次，采用 {{m.adopted}} 次，降级 {{m.calls-m.adopted}} 次，平均 {{latency(m.elapsedMs,m.calls)}}。</p>
      </div>
      <p v-if="!result.models.length">该时段没有发起外部生成请求。</p>
      <small>仅统计发起的生成请求，含失败及切回本地的调用。未接入费用账单，实际费用请核对服务商账单。</small>
    </template>
    <AssistantEvaluation />
  </section>
</template>
<style scoped>
.signals{display:grid;gap:12px;font-size:14px;min-width:0;grid-template-columns:minmax(0,1fr);font-variant-numeric:tabular-nums}
.signals .range{display:flex;gap:12px;align-items:center}
.signals .range select{width:auto}
dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(130px,100%),1fr));gap:8px;margin:0}
dl div{padding:12px;background:var(--faint);border:1px solid var(--line);border-radius:8px;display:grid;align-content:start}
dt{color:var(--note)}
dd{font-size:21px;line-height:1.65;font-weight:650;margin:0}
h3{font-size:16px;margin:5px 0 0}
details{border-top:1px solid var(--line)}
summary{min-height:44px;padding:11px 3px;cursor:pointer}
summary span{float:right;color:var(--note)}
.needs-work{color:var(--night-copy-amber,#93420c);font-weight:600}
details p:last-child{margin-bottom:9px}
@media(max-width:380px){summary span{float:none;display:block} dl{grid-template-columns:1fr 1fr} dd{font-size:18px}}
</style>

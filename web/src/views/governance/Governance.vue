<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {useHis} from '../../store'
import {confirm,roles} from '../../utils'
import type {Role} from '../../types'
import {moment,useResource} from '../clinical/records'
import AccountHistory from './AccountHistory.vue'
import BulletinDesk from './BulletinDesk.vue'
interface Rule {
  spec:{key:string;label:string;role:Role|null;min:number;max:number;initial:number}
  value:number;revision:number;operator:string|null;updatedAt:string|null
}
interface Monitor {
  captured:string;active:number;queryMillis:number;recentFailures:number;rules:Rule[];pendingOrders:number
  api:{since:string;requests:number;serverErrors:number;limited:number;slow:number;meanMillis:number;heapMiB:number;heapMaxMiB:number}
}
const tabs=['运行概况','岗位操作','业务参数','在线登录','工号变更','访问审计','院内公告']
const tab=ref(0),h=useHis(),editing=ref<Rule>(),next=ref(0),why=ref(''),group=ref('')
const {rows:info,loading,read,error}=useResource<Monitor|null>(()=>'/admin/governance/monitor',null)
const rules=computed(()=>info.value?.rules.filter(r=>tab.value===2?!r.spec.role:r.spec.role&&(!group.value||r.spec.role===group.value))||[])
const groups=computed(()=>[...new Set(info.value?.rules.flatMap(r=>r.spec.role?[r.spec.role]:[]))])
const display=(r:Rule,value=r.value)=>r.spec.role?(value?'允许':'停用'):String(value)
const locked=computed(()=>h.busy||h.offline||loading.value||!!error.value)
function edit(r:Rule){
  editing.value=r
  next.value=r.spec.role?1-r.value:r.value
  why.value=''
}
async function save(){
  const r=editing.value
  if(!r||locked.value||!why.value.trim()||next.value===r.value)return
  const command={key:r.spec.key,revision:r.revision,reason:why.value.trim(),value:next.value}
  const target=r.spec.role?roles[r.spec.role]+' · ':''
  if(!await confirm(target+r.spec.label+'，'+display(r)+' → '+display(r,command.value)+'。'+(r.spec.role?'影响该岗位所有工号。':'仅对后续业务生效。'),'核对修改范围','确认保存'))return
  if(locked.value||editing.value?.spec.key!==command.key)return
  if(await h.act('/admin/governance/rules',command,'设置已生效','PUT')){
    editing.value=undefined
    await read()
  }
}
const seen=ref(false)
watch(tab,i=>{if(i===6)seen.value=true})
onMounted(()=>void read())
</script>
<template>
<section class="gov panel">
  <nav class="go-tabs" aria-label="管理工具">
    <button v-for="(t,i) in tabs" :key="t" :aria-current="i===tab?'page':undefined" :disabled="!!editing||h.busy" @click="tab=i">{{t}}</button>
  </nav>
  <template v-if="tab<=2">
    <div class="go-toolbar">
      <h2>{{tabs[tab]}}</h2>
      <select v-if="tab===1" v-model="group" aria-label="筛选岗位" :disabled="!!editing">
        <option value="">全部岗位</option><option v-for="g in groups" :value="g" :key="g">{{roles[g]}}</option>
      </select>
      <small v-if="info">采集于 {{moment(info.captured)}}</small>
      <button class="secondary" :disabled="!!editing||loading||h.busy" @click="read()"><I name="RefreshCw" :size="16"/>{{loading?'读取中':'刷新'}}</button>
    </div>
    <p role="alert" v-if="error">{{error}}</p>
    <template v-if="tab===0&&info">
      <div class="vitals">
        <div><span>有效登录</span><strong>{{info.active}}</strong><small>按登录会话计数</small></div>
        <div><span>待确认支付</span><strong>{{info.pendingOrders}}</strong><small>含模拟支付待确认单</small></div>
        <div><span>近 15 分钟登录失败</span><strong>{{info.recentFailures}}</strong><button class="link" @click="tab=5">查看访问审计</button></div>
        <div><span>数据库查询</span><strong>{{info.queryMillis}} ms</strong><small>本次登录统计耗时</small></div>
      </div>
      <h3>应用服务</h3>
      <p>自 {{new Date(info.api.since).toLocaleString('zh-CN',{hour12:false})}} 启动后累计，长连接不计入。重启后重新统计。</p>
      <dl class="go-metrics">
        <div><dt>接口请求</dt><dd>{{info.api.requests}} 次</dd></div>
        <div><dt>平均响应</dt><dd>{{info.api.meanMillis}} ms</dd></div>
        <div><dt>耗时 ≥ 1 秒</dt><dd>{{info.api.slow}} 次</dd></div>
        <div><dt>服务错误（5xx）</dt><dd>{{info.api.serverErrors}} 次</dd></div>
        <div><dt>请求限流（429）</dt><dd>{{info.api.limited}} 次</dd></div>
        <div><dt>堆内存使用</dt><dd><progress :value="info.api.heapMiB" :max="info.api.heapMaxMiB"/>{{info.api.heapMiB}} / {{info.api.heapMaxMiB}} MiB</dd></div>
      </dl>
    </template>
    <template v-else-if="tab>0&&info">
      <p v-if="tab===1">停用后，该岗位所有工号都无法提交这项操作。重新允许后仍须满足科室、医生、单据状态等原有条件。超级管理员的权限保持不变。</p>
      <p v-else>修改候补保留时间仅影响新发放的名额。候诊人数提示按照当前就诊人前方排队人数判断。</p>
      <form v-if="editing" class="go-editor" @submit.prevent="save">
        <h3>{{editing.spec.role?roles[editing.spec.role]+' · ':''}}{{editing.spec.label}}</h3>
        <label v-if="!editing.spec.role">新值（{{editing.spec.min}} 至 {{editing.spec.max}}）
          <input type="number" required v-model.number="next" :min="editing.spec.min" :max="editing.spec.max" step="1" />
        </label>
        <span v-else>{{display(editing)}} → {{display(editing,next)}}</span>
        <label>调整原因<input required maxlength="42" v-model="why" placeholder="留存于访问审计"/></label>
        <button type="button" class="secondary" @click="editing=undefined">取消</button>
        <button class="primary" :disabled="locked||!why.trim()||next===editing.value">核对并保存</button>
      </form>
      <div class="go-table"><table>
        <thead><tr><th v-if="tab===1">岗位</th><th>项目</th><th>当前值</th><th>初始值</th><th>最近变更</th><th>操作</th></tr></thead>
        <tbody><tr v-for="r in rules" :key="r.spec.key">
          <td v-if="r.spec.role">{{roles[r.spec.role]}}</td><td>{{r.spec.label}}</td>
          <td><b :class="{'go-warn':r.spec.role&&!r.value}">{{display(r)}}</b></td><td>{{display(r,r.spec.initial)}}</td>
          <td>{{r.operator?r.operator+' · '+moment(r.updatedAt):'系统默认'}}</td>
          <td><button class="link" :disabled="locked||!!editing" @click="edit(r)">{{r.spec.role?(r.value?'停用':'允许'):'修改'}}</button></td>
        </tr></tbody>
      </table></div>
    </template>
  </template>
  <AccountHistory v-else-if="tab<6" :page="tab" :key="tab"/>
  <BulletinDesk v-show="tab===6" v-if="seen"/>
</section>
</template>
<style scoped>
.gov.panel{min-width:0;overflow-wrap:anywhere;text-align:left;padding:0 20px 16px}
@media(max-width:760px){.gov.panel{padding:0 12px 12px}}
.go-tabs{display:flex;gap:4px;border-bottom:1px solid var(--hair);flex-wrap:wrap}
.go-tabs button{min-height:42px;border-bottom:2px solid transparent;border-radius:0;font-weight:550;padding:6px 14px;color:#475569}
.go-tabs button[aria-current],.go-tabs button:not(:disabled):hover{color:#1d4ed8;background:#eff6ff;border-color:#2563eb}
.gov :deep(.go-toolbar),.gov :deep(.go-editor){display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin:16px 0}
.gov :deep(.go-toolbar h2){margin:0 auto 0 0;font-size:17px}
.gov :deep(h3){font-size:15px;margin:16px 0 8px;color:#172033}
.gov :deep(p),.gov :deep(small){color:#475569;line-height:1.65}
.gov :deep(.go-editor){background:#f5f8fc;border:1px solid #d9e6fa;border-radius:8px;padding:12px;align-items:end}
.gov :deep(.go-editor h3){width:100%;margin:0}.gov :deep(label){display:grid;gap:5px;font-size:13px;color:#475569}
.gov :deep(input),.gov :deep(select),.gov :deep(textarea){max-width:100%;width:auto}
.gov :deep(.go-table){overflow:auto;max-height:60vh}.gov :deep(table){width:100%;min-width:680px;text-align:left}
.gov :deep(th){position:sticky;top:0;background:#f5f7fa;z-index:1}
.gov :deep(td),.gov :deep(th){padding:10px 12px;border-bottom:1px solid #e2e8f0}
.gov :deep(.go-warn),.gov :deep([role=alert]){color:#b42318}
.vitals,.go-metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:14px;margin:16px 0}
.vitals>div{display:grid;gap:8px;padding:16px;background:#f7faff;border:1px solid #e3ebf7;border-radius:8px;justify-items:start}
.vitals strong{font-size:26px;font-variant-numeric:tabular-nums;color:#172033}
.go-metrics{grid-template-columns:repeat(auto-fit,minmax(280px,1fr));gap:0 24px}
.go-metrics div{display:flex;align-items:center;justify-content:space-between;gap:8px;padding:14px 0;border-bottom:1px solid var(--hair)}
.go-metrics dd{margin:0;font-weight:600;font-variant-numeric:tabular-nums}
.go-metrics progress{width:64px;accent-color:#0d9488;margin-right:8px}
@media(max-width:480px){.go-metrics{grid-template-columns:minmax(0,1fr)}.gov :deep(input){width:100%}}
</style>

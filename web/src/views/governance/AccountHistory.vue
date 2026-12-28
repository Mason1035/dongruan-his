<script setup lang="ts">
import {computed,ref,onMounted} from 'vue'
import {useHis} from '../../store'
import {confirm,roles,addDay} from '../../utils'
import type {Role} from '../../types'
import {moment,useResource} from '../clinical/records'
interface Active {account:string;portal:string;role:Role;count:number;revision:number;until:string}
interface Change {id:number;account:string;beforeRole?:Role;afterRole:Role;beforeDoctor?:number;afterDoctor?:number;beforeEnabled?:number;enabled:boolean;beforeUnit?:string;unit:string;operator:string;time:string;version:number;reset:boolean}
interface Event {id:number;actor:string;action:string;time:string}
const props=defineProps<{page:number}>()
const h=useHis(),base='/admin/governance/'
const account=ref(''),term=ref(''),category=ref('all'),from=ref(addDay(h.today,-6)),to=ref(h.today)
const parameters=ref(''),cursors=ref([0]),selected=ref<Active>(),reason=ref('')
const logins=useResource<Active[]>(()=>base+'logins'+parameters.value,[])
const changes=useResource<Change[]>(()=>base+'changes'+parameters.value,[])
const events=useResource<Event[]>(()=>base+'events'+parameters.value+'&before='+cursors.value.at(-1),[])
const active=computed(()=>props.page===3?logins:props.page===4?changes:events)
const status=computed(()=>({loading:active.value.loading.value,error:active.value.error.value,empty:!active.value.rows.value.length}))
const portals:Record<string,string>={admin:'管理中心',patient:'患者端',workbench:'医护工作台'}
const portalName=(name:string)=>portals[name]||'本地测试入口'
async function read(){
  selected.value=undefined
  cursors.value=[0]
  parameters.value='?'+new URLSearchParams(props.page===5
    ?{from:from.value,to:to.value,category:category.value,term:term.value.trim()}
    :{account:account.value.trim()}).toString()
  await active.value.read(true)
}
function turn(next:boolean){
  if(next){
    const last=events.rows.value.at(-1)
    if(!last)return
    cursors.value.push(last.id)
  }else if(cursors.value.length>1)cursors.value.pop()
  void events.read(true)
}
async function revoke(){
  const c=selected.value
  if(!c||!reason.value.trim()||h.busy||h.offline)return
  const payload={account:c.account,portal:c.portal,revision:c.revision,expectedCount:c.count,until:c.until,reason:reason.value.trim()}
  if(!await confirm('账号 '+c.account+' · '+roles[c.role]+' · '+portalName(c.portal)+'，共 '+c.count+' 个登录将失效。未提交内容可能丢失。','确认强制下线','确认下线'))return
  if(h.offline||h.busy||selected.value!==c)return
  await h.act(base+'revoke',payload,'已注销该入口下的登录')
  await read()
}
onMounted(()=>void read())
</script>
<template>
  <form class="go-toolbar" @submit.prevent="read">
    <template v-if="page===5">
      <label>开始日期<input type="date" required v-model="from" :max="to"></label>
      <label>截止日期<input type="date" required v-model="to" :min="from" :max="h.today"></label>
      <label>类型<select v-model="category"><option value="all">全部类型</option><option value="login">登录</option><option value="failure">登录失败</option><option value="staff">工号</option><option value="settings">配置与公告</option></select></label>
      <label>操作人或内容<input type="search" v-model="term" placeholder="按关键词筛选" maxlength="48"></label>
    </template>
    <template v-else>
      <h2>{{page===3?'有效登录':'工号变更记录'}}</h2>
      <input type="search" v-model="account" :placeholder="page===3?'输入完整工号或卡号':'输入完整工号'" aria-label="查询账号" maxlength="24"/>
    </template>
    <button class="secondary" :disabled="status.loading||!!selected||h.busy">{{status.loading?'查询中':'查询'}}</button>
  </form>
  <p v-if="page===3">按账号与登录入口汇总，最多显示 150 组。下线会注销该入口的现有登录，保留账号的登录资格。</p>
  <p v-else-if="page===4">展示升级后最近 150 次变更。岗位、科室和医生绑定随工号版本更新。</p>
  <p v-else>查询登录、账号、权限和系统配置记录，单次最多 93 天。医疗操作可在业务日志和就诊追溯中查看。</p>
  <form v-if="selected" class="go-editor" @submit.prevent="revoke">
    <h3>{{selected.account}} · {{portalName(selected.portal)}} · {{selected.count}} 个登录</h3>
    <label>下线原因<input v-model="reason" maxlength="42" required placeholder="填写审计说明"/></label>
    <button type="button" class="secondary" @click="selected=undefined">取消</button>
    <button class="primary" :disabled="!reason.trim()||h.offline||h.busy">核对下线范围</button>
  </form>
  <p role="alert" v-if="status.error">{{status.error}}</p>
  <div v-else-if="status.empty" class="empty">{{status.loading?'正在读取':'本页暂无符合条件的记录'}}</div>
  <div v-else class="go-table">
    <table v-if="page===3">
      <thead><tr><th>账号</th><th>岗位</th><th>登录入口</th><th>登录数</th><th>最晚到期</th><th>操作</th></tr></thead>
      <tbody><tr v-for="s of logins.rows.value" :key="s.account+'-'+s.portal">
        <td><b>{{s.account}}</b></td><td>{{roles[s.role]}}</td><td>{{portalName(s.portal)}}</td><td>{{s.count}}</td><td>{{moment(s.until)}}</td>
        <td><span v-if="s.account===h.board.actor.account">当前账号</span><button v-else class="link go-warn" :disabled="h.busy||h.offline||!!selected" @click="selected=s;reason=''">强制下线</button></td>
      </tr></tbody>
    </table>
    <table v-else-if="page===4">
      <thead><tr><th>工号 / 版本</th><th>变更前</th><th>变更后</th><th>口令</th><th>操作人</th><th>时间</th></tr></thead>
      <tbody><tr v-for="c of changes.rows.value" :key="c.id">
        <td>{{c.account}} · v{{c.version}}</td><td>{{c.beforeRole?roles[c.beforeRole]+' · '+c.beforeUnit+(c.beforeDoctor?' #'+c.beforeDoctor:'')+(c.beforeEnabled?' · 正常':' · 停用'):'新增'}}</td>
        <td>{{roles[c.afterRole]}} · {{c.unit}}{{c.afterDoctor?' #'+c.afterDoctor:''}} · {{c.enabled?'正常':'停用'}}</td>
        <td>{{c.reset?'已设置':'未变更'}}</td><td>{{c.operator}}</td><td>{{moment(c.time)}}</td>
      </tr></tbody>
    </table>
    <table v-else>
      <thead><tr><th>发生时间</th><th>操作人</th><th>操作记录</th></tr></thead>
      <tbody><tr v-for="e of events.rows.value" :key="e.id"><td>{{e.time.replace('T',' ').slice(0,19)}}</td><td>{{e.actor}}</td><td>{{e.action}}</td></tr></tbody>
    </table>
  </div>
  <div v-if="page===5" class="go-toolbar">
    <button class="secondary" @click="turn(false)" :disabled="status.loading||cursors.length<2">上一页</button>
    <span>第 {{cursors.length}} 页</span>
    <button class="secondary" @click="turn(true)" :disabled="status.loading||events.rows.value.length<100">下一页</button>
  </div>
</template>

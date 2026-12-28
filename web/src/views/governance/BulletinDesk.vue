<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {useHis} from '../../store'
import {roles,addDay,confirm} from '../../utils'
import {guardEdit} from '../../desk/workspace'
import {useResource,moment} from '../clinical/records'
import type {Bulletin} from '../../types'
const h=useHis()
const audience=ref<Bulletin['audience']>('PATIENT'),heading=ref(''),body=ref(''),lastDay=ref(addDay(h.today,6))
const audienceName=(role:Bulletin['audience'])=>role==='ALL'?'全部用户':roles[role]
const {rows,read,error,loading}=useResource<Bulletin[]>(()=>'/bulletins/sent',[])
const today=ref(Date.now())
guardEdit({scope:'governance',label:()=>'院内公告',dirty:()=>!!(heading.value.trim()||body.value.trim())})
function state(n:Bulletin){return n.withdrawnAt?'已撤回':new Date(n.endAt).getTime()<=today.value?'已到期':'发布中'}
async function refresh(){await read();today.value=Date.now()}
async function send(){
  if(h.busy||h.offline||!heading.value.trim()||!body.value.trim())return
  const post={heading:heading.value.trim(),body:body.value.trim(),audience:audience.value,lastDay:lastDay.value}
  if(!await confirm('将向'+audienceName(post.audience)+'发布《'+post.heading+'》，显示至 '+post.lastDay+' 当天结束。请确认不含就诊人信息。','发布院内公告','确认发布'))return
  if(await h.act('/bulletins',post,'公告已发布')){
    heading.value=body.value=''
    await refresh()
  }
}
async function withdraw(n:Bulletin){
  if(h.busy||h.offline||!await confirm('《'+n.heading+'》将从'+audienceName(n.audience)+'的消息中心移除。已读记录保留。','撤回公告','确认撤回'))return
  if(await h.act('/bulletins/'+n.id+'/withdraw',{},'公告已撤回'))await refresh()
}
onMounted(()=>void refresh())
</script>
<template>
  <form class="go-editor" @submit.prevent="send">
    <h3>发布公告</h3>
    <label>接收范围<select v-model="audience"><option v-for="(label,key) of roles" :key="key" :value="key">{{label}}</option><option value="ALL">全部用户</option></select></label>
    <label>显示至当日结束<input type="date" v-model="lastDay" :min="h.today" :max="addDay(h.today,90)" required></label>
    <label class="stretch">标题<input v-model="heading" maxlength="70" required></label>
    <label class="full">正文<textarea v-model="body" rows="3" maxlength="500" required placeholder="请勿包含患者信息、口令或未经核实的医疗建议。"></textarea></label>
    <button class="primary" :disabled="h.offline||h.busy||!body.trim()||!heading.trim()">核对并发布</button>
    <small>用户确认阅读后生成回执。家庭代办按账号与就诊卡组合分别计数。</small>
  </form>
  <div class="go-toolbar"><h2>已发布公告 · 最近 100 条</h2><button class="secondary" @click="refresh" :disabled="loading||h.offline">刷新回执</button></div>
  <p v-if="error" role="alert">{{error}}</p>
  <div v-else-if="!rows.length" class="empty">{{loading?'正在读取':'尚未发布公告'}}</div>
  <div v-else class="go-table">
    <table>
      <thead><tr><th>标题 / 正文</th><th>接收范围</th><th>发布时间</th><th>结束时间</th><th>已读回执</th><th>状态</th><th>操作</th></tr></thead>
      <tbody><tr v-for="n in rows" :key="n.id">
        <td><details><summary>{{n.heading}}</summary><p>{{n.body}}</p></details></td>
        <td>{{audienceName(n.audience)}}</td><td>{{moment(n.publishedAt)}}</td><td>{{moment(n.withdrawnAt||n.endAt)}}</td><td>{{n.receipts}}</td><td>{{state(n)}}</td>
        <td><button class="link go-warn" v-if="state(n)==='发布中'" :disabled="h.offline||h.busy" @click="withdraw(n)">撤回</button></td>
      </tr></tbody>
    </table>
  </div>
</template>
<style scoped>
.stretch{flex:1 0 200px}.full{width:100%}summary{cursor:pointer;color:#1d4ed8}details{min-width:140px;max-width:32em;white-space:normal}details p{white-space:pre-wrap}
</style>

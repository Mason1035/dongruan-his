<script setup lang="ts">
import { computed,ref,watch } from 'vue'
import type { Note,Reading } from '../../types'
import { useResource,moment } from './records'
import { vid } from '../../utils'
const p=defineProps<{id:number;revision:number}>()
interface History {editions:(Note & {actor:string})[];tests:{visitId:number;day:string;itemId:number;item:string;orderId:number;readings:Reading[]}[]}
const {rows,read,error,loading}=useResource<History>(()=>'/clinical/visits/'+p.id+'/versions',{editions:[],tests:[]})
const opened=ref(false),version=ref<number>()
const selected=computed(()=>rows.value.editions.find(n=>n.revision===version.value)||rows.value.editions[0])
const past=computed(()=>rows.value.editions.find(n=>n.revision===(selected.value?.revision||1)-1))
const names={complaint:'主诉',history:'现病史',allergy:'过敏史',diagnosis:'诊断',advice:'处理意见'}
const detailNames={pastHistory:'既往史',personalHistory:'个人史',familyHistory:'家族史',exam:'体格检查',auxiliary:'辅助检查',preliminary:'初步判断',diagnosisCode:'诊断编码'}
watch(()=>[p.id,p.revision,opened.value],()=>{if(opened.value)void read(true)})
</script>
<template>
<details class="editions" @toggle="opened=($event.target as HTMLDetailsElement).open">
  <summary>病历版本对照与历次检验</summary>
  <p v-if="loading">正在载入记录…</p>
  <p v-else-if="error" class="warning">{{error}} <button class="link" @click="read()">重试</button></p>
  <template v-else>
    <label v-if="selected">对照版本
      <select :value="selected.revision" @change="version=Number(($event.target as HTMLSelectElement).value)">
        <option v-for="n in rows.editions" :key="n.revision" :value="n.revision">第 {{n.revision}} 版 · {{moment(n.updatedAt)}} · {{n.actor}}</option>
      </select>
    </label>
    <div v-if="selected" class="compare">
      <div><b>项目</b><b>第 {{selected.revision}} 版{{selected.confirmedAt?' · 已确认':''}}</b><b>{{past?'第 '+past.revision+' 版':'无上一版'}}</b></div>
      <div v-for="(label,k) in names" :key="k"><small>{{label}}</small><span :class="{change:past && past[k]!==selected[k]}">{{selected[k]||'—'}}</span><span>{{past?.[k]||'—'}}</span></div>
      <template v-for="(label,k) in detailNames" :key="k">
        <div v-if="selected.details?.[k]||past?.details?.[k]"><small>{{label}}</small><span :class="{change:past && past.details?.[k]!==selected.details?.[k]}">{{selected.details?.[k]||'—'}}</span><span>{{past?.details?.[k]||'—'}}</span></div>
      </template>
    </div>
    <p v-else>暂无可对照的历史版本。</p>
    <h4>本次与本人既往接诊的检验结果</h4>
    <p v-if="!rows.tests.length">暂无可对照的已发布指标。</p>
    <section v-for="t of rows.tests" :key="t.orderId"><b>{{t.day}} · {{t.item}}</b>　<small>{{vid(t.visitId)}} / #{{t.orderId}}</small>
      <p v-for="(r,i) in t.readings" :key="i">{{r.name}}　{{r.value}} {{r.unit}}　{{r.flag==='HIGH'?'偏高':r.flag==='LOW'?'偏低':''}}</p>
    </section>
  </template>
</details>
</template>
<style scoped>
.editions{border-block-start:1px solid var(--line);margin-top:12px;line-height:1.65}
.editions summary{cursor:pointer;line-height:44px;font-weight:600}
.editions h4{margin:12px 0 4px}.editions select{max-width:100%}
.compare>div{display:grid;grid-template-columns:18% 1fr 1fr;gap:8px;padding:6px 0;border-bottom:1px solid var(--line);overflow-wrap:anywhere;white-space:pre-line}
.change{color:var(--teal-dark);font-weight:600}.change:before{content:"改 ";font-size:12px}
</style>

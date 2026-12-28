<script setup lang="ts">
import {computed, onMounted, ref} from 'vue'
import { directoryHint, entryPoints } from '../directoryHint'

const props = defineProps<{departments:string[]}>()
const emit = defineEmits<{select:[department:string],close:[]}>()
const search = ref('')
const answer = computed(()=>directoryHint(search.value,props.departments))
const title = ref<HTMLElement>()
onMounted(()=>title.value?.focus({preventScroll:true}))
function pick(dept:string) {
  if(answer.value.kind==='urgent') return
  search.value=dept
}
function reset(){
  search.value=''
}
</script>

<template>
  <section class="triage" aria-label="按部位找科室">
    <div class="triage-title">
      <h3 ref="title" tabindex="-1">想看哪个部位？</h3>
      <button type="button" class="link" @click="emit('close')">返回科室列表</button>
    </div>
    <p>点选部位，或输入简短关键词。仅在本机匹配，不保存内容。</p>
    <div class="triage-query">
      <I name="Search" :size="18" />
      <input v-model="search" type="text" maxlength="60" placeholder="例如咳嗽、胃胀、眼睛" aria-label="导诊关键词"
        autocomplete="off" enterkeyhint="done" @keydown.enter.prevent="($event.currentTarget as HTMLInputElement).blur()" />
      <button type="button" v-if="search" aria-label="清空导诊关键词" @click="reset"><I name="CircleX" :size="19" /></button>
    </div>
    <div class="triage-reply" aria-live="polite" :class="answer.kind">
      <template v-if="answer.kind==='urgent'">
        <b>如遇紧急情况，请立即拨打 120 或前往急诊。</b>
        <p>请勿等待线上挂号或候补。</p>
      </template>
      <template v-else-if="answer.kind==='directory'">
        <div><strong>{{ answer.department }}</strong><p>请以医院实际分诊为准。</p></div>
        <button type="button" class="primary" @mousedown.prevent @click="emit('select',answer.department)">查看号源<I name="ChevronRight" :size="17"/></button>
      </template>
      <template v-else-if="answer.kind==='outside'">这里仅提供科室查询。诊断与用药问题请咨询医生。</template>
      <template v-else-if="answer.kind==='unknown'">未匹配到明确的在院科室，请向一楼导诊台咨询。</template>
    </div>
    <div class="triage-body" v-if="answer.kind!=='urgent'">
      <svg viewBox="0 0 300 250" aria-hidden="true" preserveAspectRatio="none">
        <defs>
          <linearGradient id="bodyFill" x1="0" y1="0" x2="0.7" y2="1">
            <stop stop-color="#74c6b6"/><stop offset="1" stop-color="#c0e6df"/>
          </linearGradient>
        </defs>
        <ellipse cx="150" cy="235" rx="37" ry="5" fill="#bfded8" opacity=".5"/>
        <g fill="url(#bodyFill)" stroke="#559e94" stroke-width="1.1">
          <path d="M143 44v10l-21 7q-7 3-8 13l-5 31-5 27q0 10 7 6l8-24 10-34 4 23-6 29 6 53 3 39-6 7q-1 5 14 3l4-52 2-40 2 40 4 52q15 2 14-3l-6-7 3-39 6-53-6-29 4-23 10 34 8 24q7 4 7-6l-5-27-5-31q-1-10-8-13l-21-7V44Z"/>
          <path d="M133 28C133 5 167 5 167 28Q166 49 150 52Q134 49 133 28Z"/>
        </g>
        <g fill="none" stroke="#f2fffe" stroke-width="2" stroke-linecap="round">
          <path d="M150 56v15m-9 7 9-8 9 8M139 30h4m14 0h4"/>
          <path d="M142 72q-8 2-8 19 0 6 11-1l1-16q-1-6-4-2Zm16 0q8 2 8 19 0 6-11-1l-1-16q1-6 4-2Z"/>
          <path d="M146 100q1 6 7 5c14-2 6 19-8 13l-5 4"/>
        </g>
        <g fill="none" stroke="#579e96" stroke-width="1.2">
          <path d="M84 37H119L140 30M84 92H118L140 84M84 147H118L145 115M216 92H183L158 85M216 147H175L157 144M216 202H196"/>
        </g>
        <g v-for="(pt,i) in [[140,30],[140,84],[145,115],[158,85],[157,144],[196,202]]" :key="i">
          <circle :cx="pt[0]" :cy="pt[1]" r="8" fill="#00786c" opacity=".18"/>
          <circle :cx="pt[0]" :cy="pt[1]" r="4.6" stroke="white" stroke-width="1.6"
            :fill="answer.kind==='directory' && entryPoints[i]?.dept===answer.department ? '#cc600c':'#00786c'"/>
        </g>
      </svg>
      <button type="button" v-for="point in entryPoints" :key="point.dept" :class="point.side"
        :style="{top:point.y+'%'}" :aria-pressed="answer.kind==='directory' && answer.department===point.dept"
        @mousedown.prevent @click="pick(point.dept)">{{ point.label }}</button>
    </div>
    <p v-if="answer.kind!=='urgent'" class="triage-note">本工具只帮您查找门诊科室。紧急情况请立即求助急诊或拨打 120。</p>
  </section>
</template>

<style scoped>
.triage{display:grid;gap:10px;max-width:500px;width:100%;margin:auto;color:var(--ink)}
.triage-title,.triage-query,.triage-reply{display:flex;align-items:center;justify-content:space-between;gap:9px;flex-wrap:wrap}
.triage-title button{min-height:44px}
.triage-title h3{outline:none}
.triage p{line-height:1.6;margin:0;font-size:.96em;color:var(--mid)}
.triage-query{border-radius:12px;background:var(--paper);border:1px solid var(--line);gap:4px;padding-left:11px;flex-wrap:nowrap;color:var(--mid)}
.triage-query:focus-within{border-color:var(--teal)}
.triage-query input{min-width:0;flex:1;border:0;box-shadow:none;padding:6px;background:transparent;height:48px;font-size:16px}
.triage-query button{display:grid;place-content:center;width:44px;height:44px}
.triage-reply{border-radius:12px;padding:12px 14px;background:var(--paper);font-size:1em;line-height:1.6}
.triage-reply.empty{display:none}
.triage-reply.directory{background:var(--mint)}
.triage-reply strong{color:var(--teal-dark);font-weight:650;font-size:1.16em}
.triage-reply button{min-height:46px;padding:10px 14px}
.triage-reply.urgent{color:var(--night-copy-red, #a12b2a);background:var(--night-tint-red, #fff2ee)}
.triage-reply.urgent p{color:inherit}
.triage-body{position:relative;border-radius:20px;background:linear-gradient(135deg,#f4f9fa,#e5f6f1);height:clamp(248px,41vh,332px)}
.triage-body svg{position:absolute;inset:0;width:100%;height:100%}
.triage-body button{position:absolute;transform:translateY(-50%);width:30%;min-height:44px;line-height:1.2;font-weight:600;color:var(--night-copy-mint, #07554b);background:var(--night-surface, white);border:1px solid var(--night-edge, #d1e7e3);border-radius:11px;padding:4px 1px;font-size:1em}
.triage-body button.left{left:2%}.triage-body button.right{right:2%}
.triage-body button[aria-pressed=true]{background:var(--night-solid-brand, var(--teal));border-color:var(--teal);color:white}
.triage-note{padding:0 3px}
@media(max-width:374px){.triage-reply .primary{flex:1 1 100%}}
@media(max-height:480px){.keyboard-open .triage>p:not(.triage-note){display:none}}
</style>

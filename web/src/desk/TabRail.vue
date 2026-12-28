<script setup lang="ts">
import { nextTick, ref, watch, onMounted, onBeforeUnmount } from 'vue'
import type { Tab } from './workspace'
const props = defineProps<{ tabs: Tab[]; current: string; label: string; latest?: Tab; allowEmpty?: boolean }>()
const emit = defineEmits<{ go:[key:string]; pin:[key:string]; close:[keys:string[]] }>()
const menu = ref(false)
const rail = ref<HTMLElement>()
const host = ref<HTMLElement>()
const more = ref<HTMLButtonElement>()
function reveal() {
  nextTick(() => {
    const track=rail.value, active=track?.querySelector<HTMLElement>('.active')
    if (!track || !active) return
    const { left, right }=active.getBoundingClientRect()
    const rect=track.getBoundingClientRect()
    if (left < rect.left) track.scrollLeft -= rect.left - left
    else if (right > rect.right) track.scrollLeft += right - rect.right
  })
}
watch(() => [props.current,props.tabs.map(t=>t.key).join(',')], reveal, {immediate:true})
function outside(e: Event) { if (!host.value?.contains(e.target as Node)) menu.value = false }
onMounted(() => document.addEventListener('pointerdown', outside))
onBeforeUnmount(() => document.removeEventListener('pointerdown', outside))
function move(i: number, by: number) {
  if (!props.tabs.length) return
  const n=(i+by+props.tabs.length)%props.tabs.length
  const tab=props.tabs[n]!
  emit('go',tab.key)
  nextTick(()=>rail.value?.querySelectorAll<HTMLButtonElement>('.rail-visit')[n]?.focus())
}
const others=()=>props.tabs.filter(t=>t.key!==props.current&&!t.pinned).map(t=>t.key)
</script>
<template>
  <div class="task-rail" ref="host" @keydown.esc="menu=false; more?.focus()" @focusout="($event.relatedTarget && !host?.contains($event.relatedTarget as Node)) && (menu=false)">
    <div ref="rail" class="rail-track" role="group" :aria-label="label">
      <div v-for="(tab,i) of tabs" :key="tab.key" class="rail-item" :class="{ active:tab.key===current }">
        <button type="button" class="rail-visit" :aria-label="label+' · '+tab.label+(tab.hint?' · '+tab.hint:'')+(tab.dirty?' · 有未提交内容':'')" :aria-current="tab.key===current?'page':undefined" :title="[tab.label,tab.hint].filter(Boolean).join(' · ')"
          @click="emit('go',tab.key)" @keydown.left.prevent="move(i,-1)" @keydown.right.prevent="move(i,1)">
          <I :name="tab.pinned?'Pin':tab.icon" :size="15" />
          <span>{{tab.label}}</span><small v-if="tab.hint">{{tab.hint}}</small><em v-if="tab.dirty" aria-label="未提交">*</em>
        </button>
        <button type="button" v-if="!tab.pinned && (allowEmpty || tabs.length>1)" class="rail-x" :aria-label="'关闭'+tab.label+(tab.hint||'')" @click="emit('close',[tab.key])"><I name="X" :size="14" /></button>
      </div>
      <slot />
    </div>
    <button type="button" class="rail-more" ref="more" :aria-label="label+'操作'" :aria-expanded="menu" @click="menu=!menu"><I name="ChevronDown" :size="16" /></button>
    <div v-if="menu" class="desk-fly rail-actions" @click="menu=false">
      <button v-if="current" @click="emit('pin',current)"><I name="Pin" :size="16"/>{{ tabs.find(t=>t.key===current)?.pinned ? '取消固定':'固定当前标签' }}</button>
      <button :disabled="!others().length" @click="emit('close',others())"><I name="X" :size="16"/>关闭其他未固定标签</button>
      <button :disabled="!latest" @click="latest && emit('go',latest.key)"><I name="RotateCcw" :size="16"/>恢复最近关闭{{ latest?' · '+latest.label:'' }}</button>
      <div v-if="tabs.length>1" class="rail-list">
        <button v-for="t in tabs" :key="t.key" @click="emit('go',t.key)"><I :name="t.pinned?'Pin':t.icon" :size="15" />{{t.label}} {{t.hint}}</button>
      </div>
    </div>
  </div>
</template>
<style scoped>
.task-rail,.rail-track,.rail-item,.rail-visit {display:flex;align-items:center;min-width:0}
.task-rail {position:relative;background:var(--surface);border-bottom:1px solid var(--line);height:40px;flex-shrink:0}
.rail-track {flex:1;height:100%;overflow:auto hidden;scrollbar-width:thin;scrollbar-color:var(--line) transparent}
.rail-item {height:100%;flex:none;border-right:1px solid var(--line);padding:0 8px 0 0;position:relative;gap:2px}
.rail-item:hover {background:var(--well)}
.rail-item.active {background:var(--wash);color:var(--action)}
.rail-item.active:before {content:'';height:2px;background:var(--brand);position:absolute;inset:auto 0 0}
.rail-visit {height:100%;gap:7px;padding:0 6px 0 14px;font-size:13px;font-weight:500;white-space:nowrap}
.rail-visit span {max-width:13em;overflow:hidden;text-overflow:ellipsis}
.active .rail-visit {font-weight:600}
.rail-visit small {font-size:12px;color:inherit}
.rail-visit em {color:var(--orange)}
.rail-x {width:22px;height:22px;justify-content:center;border-radius:5px;color:var(--mid)}
.rail-x:hover {color:var(--red);background:var(--alert-bg)}
.rail-more {height:100%;width:40px;justify-content:center;border-left:1px solid var(--line)}
.rail-more:hover {color:var(--action);background:var(--wash)}
.rail-actions {top:100%;right:4px;min-width:210px;max-width:min(365px,90vw)}
.rail-list {border-top:1px solid var(--line);margin-top:4px;padding-top:4px;max-height:36vh;overflow:auto}
.rail-track button:focus-visible {outline-offset:-3px}
@media(max-width:768px){.task-rail{height:46px}.rail-more,.rail-x{height:44px;width:44px}.rail-item{padding-right:0}}
</style>

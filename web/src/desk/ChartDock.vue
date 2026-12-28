<script setup lang="ts">
import { nextTick, onActivated, onDeactivated, ref } from 'vue'
defineOptions({inheritAttrs:false})
const props=defineProps<{blocked?:boolean;beforeClose:(done:()=>void)=>Promise<void>}>()
const emit=defineEmits<{close:[]}>()
const sheet=ref<HTMLElement>()
let remembered=0
function close(){void props.beforeClose(()=>emit('close'))}
function top(){if(sheet.value)sheet.value.scrollTop=0}
defineExpose({top})
function remember(){remembered=sheet.value?.scrollTop||0}
onDeactivated(remember)
onActivated(()=>nextTick(()=>{ if (sheet.value) sheet.value.scrollTop=remembered }))
</script>
<template>
  <section class="encounter chart-dock" aria-label="就诊详情">
    <div class="dock-editor" :class="{blocked}">
      <div ref="sheet" class="dock-sheet" @scroll.passive="remember">
        <button type="button" aria-label="关闭就诊详情" title="关闭当前病历" class="el-drawer__close-btn dock-exit" @click="close"><I name="X" :size="18"/></button>
        <slot />
      </div>
      <div v-if="$slots.footer" class="dock-completion"><slot name="footer" /></div>
    </div>
    <slot name="context"/>
  </section>
</template>

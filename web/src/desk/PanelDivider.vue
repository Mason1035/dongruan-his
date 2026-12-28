<script setup lang="ts">
import { ref } from 'vue'
import { remember } from './workspace'
const p=defineProps<{label:string;min:number;max:number;initial:number;preference:string}>()
const value=defineModel<number>({required:true})
const drag=ref<{x:number; width:number}>()
function adjust(width:number){
  value.value=Math.min(p.max,Math.max(p.min,Math.round(width)))
}
try {
  const saved=Number(localStorage.getItem(p.preference))
  if (Number.isFinite(saved) && saved>0) adjust(saved)
} catch { /* Optional, non-clinical local preference. */ }
function start(event:PointerEvent){
  if (event.button!==0) return
  const node=event.currentTarget as HTMLElement
  drag.value={x:event.clientX,width:value.value}
  node.setPointerCapture(event.pointerId)
}
function move(event:PointerEvent){ if (drag.value) adjust(drag.value.width+event.clientX-drag.value.x) }
function commit(next=value.value){ drag.value=undefined;adjust(next);remember(p.preference,value.value) }
</script>
<template>
  <div class="pane-divider" tabindex="0" role="separator" aria-orientation="vertical"
    :aria-label="label" :aria-valuemin="min" :aria-valuemax="max" :aria-valuenow="value" :aria-valuetext="value+' 像素'"
    title="拖动或用左右方向键调整宽度，双击复位" :class="{dragging:drag}"
    @pointerdown.prevent="start" @pointermove="move" @lostpointercapture="commit()" @dblclick="commit(initial)"
    @keydown.left.prevent="commit(value-12)" @keydown.right.prevent="commit(value+12)"
    @keydown.home.prevent="commit(min)" @keydown.end.prevent="commit(max)" @keydown.enter.prevent="commit(initial)">
    <I name="GripVertical" :size="14"/>
  </div>
</template>
<style scoped>
.pane-divider {display:flex;align-items:center;justify-content:center;position:relative;cursor:col-resize;touch-action:none;user-select:none;color:var(--mid)}
.pane-divider:is(:hover,:focus-visible,.dragging) {color:var(--action);background:var(--navigation-wash,#2563eb12)}
.pane-divider svg {flex:none}
</style>

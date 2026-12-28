<script setup lang="ts">
import { ref } from 'vue'
import type { GridControls } from './grid'
defineProps<{grid:GridControls}>()
const expanded=ref(false)
const trigger=ref<HTMLButtonElement>()
function escape(){if(expanded.value){expanded.value=false;trigger.value?.focus()}}
</script>
<template>
  <div class="grid-options" @keydown.esc="escape">
    <button type="button" class="secondary" ref="trigger" :aria-expanded="expanded" @click="expanded=!expanded"><I name="Columns3" :size="15"/>列设置</button>
    <button v-if="grid.sort" type="button" class="link" @click="grid.sortBy('')"><I name="RotateCcw" :size="14"/>恢复原顺序</button>
    <div v-if="grid.count" class="grid-selection" role="group" aria-label="已选择记录">
      <strong role="status">已选 {{grid.count}} 项</strong>
      <slot/>
      <button type="button" class="link" :aria-pressed="grid.only" @click="grid.isolate">{{ grid.only?'显示全部':'仅看已选' }}</button>
      <button type="button" class="link" @click="grid.clear">清空选择</button>
    </div>
    <div v-if="expanded" class="grid-columns" role="group" aria-label="表格列设置">
      <b>显示列</b>
      <label v-for="c of grid.columns" :key="c.key"><input type="checkbox" :checked="!grid.collapsed.includes(c.key)" @change="grid.toggleColumn(c.key)"/>{{c.label}}</label>
      <label><input type="checkbox" :checked="grid.fixed" @change="grid.pin"/>固定首列及操作列</label>
      <button type="button" class="link" @click="grid.restore">恢复默认</button>
      <button type="button" class="link" @click="escape">收起</button>
    </div>
  </div>
</template>

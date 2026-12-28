<script setup lang="ts">
import {computed} from 'vue'
import type {GridControls} from './grid'
const p=defineProps<{grid:GridControls;field:string;label:string;page?:{id:number}[];plain?:boolean}>()
const active=computed(()=>p.grid.sort===p.field)
const ids=computed(()=>p.page?.map(r=>r.id)||[])
const count=computed(()=>ids.value.filter(id=>p.grid.selected.has(id)).length)
const all=computed(()=>ids.value.length>0 && count.value===ids.value.length)
</script>
<template>
  <th v-if="plain || !grid.collapsed.includes(field)"
      :aria-sort="!plain && active?grid.descending?'descending':'ascending':undefined">
    <template v-if="plain">{{label}}</template>
    <div v-else class="grid-head">
      <label v-if="page" class="grid-check">
        <input type="checkbox" :disabled="!ids.length" :checked="all" :indeterminate="count>0 && !all" aria-label="全选当前页" @change="grid.togglePage(ids)" />
      </label>
      <button type="button" :title="label+' · '+(active?grid.descending?'恢复默认顺序':'改为降序':'改为升序')" @click="grid.sortBy(field)">
        {{label}}<I :name="active?grid.descending?'ArrowDown':'ArrowUp':'ArrowUpDown'" :size="13"/>
      </button>
    </div>
  </th>
</template>

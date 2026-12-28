<script setup lang="ts">
import type { GridControls } from './grid'
defineProps<{grid:GridControls;id:number;label:string}>()
</script>
<template>
  <label class="grid-check" @click.stop>
    <input type="checkbox" :aria-label="'选择'+label" :checked="grid.selected.has(id)" @change="grid.toggle(id)" />
  </label>
</template>

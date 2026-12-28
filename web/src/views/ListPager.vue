<script setup lang="ts">
defineProps<{ pages: number; total: number }>()
const page = defineModel<number>({ required: true })
</script>
<template>
  <div v-if="total" class="pager">
    <span>共 {{ total }} 条</span>
    <button class="icon-btn" :disabled="page <= 1" @click="page--" aria-label="上一页">
      <I name="ChevronLeft" />
    </button>
    {{ page }} / {{ pages }}
    <button class="icon-btn" :disabled="page >= pages" @click="page++" aria-label="下一页">
      <I name="ChevronRight" />
    </button>
  </div>
</template>

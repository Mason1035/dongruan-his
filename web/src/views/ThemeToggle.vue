<script setup lang="ts">
import { Moon, Sun } from 'lucide-vue-next'
import { night, toggleTheme } from '../theme'
</script>
<template>
  <button type="button" class="night-switch" aria-label="夜间模式" :aria-pressed="night" @click="toggleTheme">
    <Sun v-if="night" :size="17" /><Moon v-else :size="17" />
    <span>夜间模式</span><span class="switch-dot" aria-hidden="true"></span>
  </button>
</template>
<style scoped>
.night-switch {display:inline-flex;align-items:center;gap:7px;min-height:44px;color:inherit;font-weight:550;font-size:14px;white-space:nowrap}
.switch-dot{width:32px;height:19px;padding:3px;border-radius:99px;background:#738496;display:flex}
.switch-dot::after {width:13px; height:13px;content:''; background:white;border-radius:50%}
[aria-pressed=true] .switch-dot{background:#008576; justify-content:flex-end}
@media print {.night-switch{display:none}}
</style>

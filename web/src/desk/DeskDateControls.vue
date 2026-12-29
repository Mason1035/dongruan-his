<script setup lang="ts">
import { useHis } from '../store'
import { portal } from '../api'
import { addDay } from '../utils'

const h = useHis()
const admin = portal === 'admin'
</script>

<template>
  <label class="datepick"><I name="CalendarDays" :size="16"/><input
    type="date" :value="h.day" :aria-label="admin?'管理日期':'工作日期'" :max="addDay(h.today,6)"
    @change="h.pickDay(($event.target as HTMLInputElement).value)" /></label>
  <button v-if="h.day!==h.today" class="link" @click="h.pickDay(h.today)" title="回到今天">今天</button>
  <button aria-label="刷新当前工作日" title="刷新当前工作日" class="icon-btn desk-refresh" :disabled="h.pending||h.busy" @click="h.pickDay(h.day)"><I name="RefreshCw" :size="16"/></button>
</template>

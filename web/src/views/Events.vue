<script setup lang="ts">
import { computed, ref } from 'vue'
import { useHis } from '../store'
import { time, ticket, vid } from '../utils'
const h = useHis(),
  q = ref('')
const props = defineProps<{ compact?: boolean; full?: boolean }>()
function style(s: string) {
  if (s.includes('开立') || s.includes('执行')) return ['file', 'ClipboardPlus']
  if (s.includes('挂号')) return ['reg', 'TicketCheck']
  if (s.includes('费') || s.includes('收款')) return ['pay', 'Wallet']
  if (s.includes('叫号')) return ['speaker', 'Megaphone']
  if (s.includes('药')) return ['reg', 'Pill']
  return ['doctor', 'Stethoscope']
}
const rows = computed(() =>
  h.events
    .map((e) => ({ ...e, v: h.visit(e.registerId || -1), icon: style(e.activity) }))
    .filter((e) =>
      [e.actor, e.activity, e.v?.realName, e.registerId ? vid(e.registerId) : '']
        .join(' ')
        .includes(q.value.trim()),
    )
    .slice(0, props.compact ? 5 : 300),
)
function open(id: number | null) {
  if (id) {
    h.show = ''
    h.view(id)
  }
}
</script>
<template>
  <section :class="{ panel: compact || full }" class="events">
    <div v-if="compact" class="panel-title">
      <h2>工作动态</h2>
      <RouterLink v-if="h.role === 'ADMIN'" to="/log" class="all"
        >全部记录<I name="ChevronRight" :size="15" /></RouterLink
      ><button v-else class="all" @click="h.show = 'notifications'">
        更多<I name="ChevronRight" :size="15" />
      </button>
    </div>
    <div v-if="full" class="toolbar">
      <label class="finder"
        ><I name="Search" /><input
          type="search"
          v-model="q"
          placeholder="操作人、患者或事件"
          aria-label="筛选操作记录" /></label
      ><span class="muted">当日最近 300 条记录</span>
    </div>
    <div class="event-list">
      <button
        v-for="e in rows"
        :key="e.id"
        :disabled="!e.registerId"
        class="event"
        @click="open(e.registerId)"
      >
        <span class="eicon" :class="e.icon[0]"><I :name="e.icon[1]!" :size="16" /></span>
        <span class="ename"
          ><b>{{ e.activity }}</b
          ><small
            >{{ e.actor }}<template v-if="e.v"> · {{ ticket(e.v.queueNo) }} {{ e.v.realName }}</template
            ><template v-else-if="e.registerId"> · {{ vid(e.registerId) }}</template></small
          ></span
        >
        <time>{{ time(e.createdAt) }}</time>
      </button>
      <div class="empty" v-if="!rows.length"><I name="History" :size="30" />暂无工作动态</div>
    </div>
  </section>
</template>

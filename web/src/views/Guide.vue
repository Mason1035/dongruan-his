<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useHis } from '../store'
import GuideMap from './GuideMap.vue'

const h = useHis(),
  route = useRoute()
const rooms = [
  ['挂号收费', '候诊大厅', '门诊药房'],
  ['检查区', '检验区', '处置区'],
  ['呼吸内科', '消化内科', '心血管内科'],
  ['普外科', '儿科', '眼科'],
]

// Map labels describe fixed locations in the teaching building. A newly
// configured desk must never be silently projected onto a different floor.
const guide = computed(() => {
  const places = rooms.flat()
  const current = route.query.clinic ? h.doctor(Number(route.query.clinic)) : undefined
  const name = current?.department || String(route.query.to || '')
  if (!name && !route.query.clinic) return { start: 1, label: '', locations: [] }
  const physicalDesk = h.board.services.some((item) => item.destination === name) || name === '1F · 门诊药房'
  const label = physicalDesk ? name.replace(/^[1-9]F · /, '') : name
  const index = places.indexOf(label)
  const prefix = Math.floor(index / 3) + 1 + 'F · '
  const matches = current ? [current] : h.board.doctors.filter((d) => d.department === name)
  const locations = physicalDesk ? [name] : matches.map((d) => d.name + ' · ' + d.room)
  const mapped =
    index >= 0 && (physicalDesk ? name === prefix + label : matches.every((d) => d.room.startsWith(prefix)))
  return {
    start: mapped ? index : -1,
    label: physicalDesk ? '办理地点' : matches.length ? name : '',
    locations,
  }
})
</script>
<template>
  <section v-if="guide.start < 0" class="panel directory-location">
    <I name="MapPin" :size="26" />
    <small>院内导览 · 当前安排</small>
    <h2>{{ guide.label || '请核对办理地点' }}</h2>
    <strong v-for="location in guide.locations" :key="location">{{ location }}</strong>
    <p>此位置暂未收录在楼层图中。请按最新就诊指引前往，或向一楼导诊台确认。</p>
    <div class="buttonrow">
      <RouterLink v-if="h.role === 'PATIENT'" class="primary" to="/patient">返回就诊卡</RouterLink>
      <RouterLink class="secondary" to="/guide">浏览楼层图</RouterLink>
    </div>
  </section>
  <GuideMap v-else :rooms="rooms" :start="guide.start" />
</template>
<style scoped>
.directory-location {
  display: grid;
  gap: 14px;
  justify-items: start;
  padding: clamp(20px, 4vw, 40px);
  overflow-wrap: anywhere;
}
.directory-location svg,
.directory-location strong {
  color: var(--teal);
}
.directory-location strong {
  font-size: 20px;
}
.directory-location p {
  margin: 0;
  line-height: 1.75;
  color: var(--mid);
}
.directory-location .buttonrow {
  flex-wrap: wrap;
  gap: 10px;
}
</style>

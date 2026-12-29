<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useHis } from '../store'
import GuideMap from './GuideMap.vue'
import { resolveLocation } from './wayfinding/wayfindingData'

const h = useHis()
const route = useRoute()
const guide = computed(() =>
  resolveLocation(String(route.query.to ?? ''), String(route.query.clinic ?? ''), h.board.doctors, h.board.services),
)
</script>
<template>
  <section v-if="!guide.place" class="panel directory-location">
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
  <GuideMap v-else :start="guide.place" :address="route.fullPath" />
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

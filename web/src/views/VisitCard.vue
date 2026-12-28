<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, ref } from 'vue'
import { useHis } from '../store'

const VisitCode = defineAsyncComponent(() => import('./VisitCode.vue'))
const h = useHis()
const delegated = computed(() => h.board.actor.ownerId !== h.board.actor.patientId)
const name = computed(() => h.board.profile?.realName || '')
const number = computed(() => String(h.board.actor.patientId))
const hiddenName = computed(() => {
  const chars = Array.from(name.value)
  return chars.length > 1 ? chars[0] + '＊' : '＊'
})
const hiddenNumber = computed(() => number.value.length < 3 ? '••••' : '••••' + number.value.slice(1).slice(-3))
const reveal = ref(false),
  issuing = ref(false)
let hideTimer = 0
function hide() {
  clearTimeout(hideTimer)
  reveal.value = false
}
function toggle() {
  if (reveal.value) return hide()
  reveal.value = true
  hideTimer = window.setTimeout(hide, 15000)
}
function open() {
  hide()
  issuing.value = true
}
document.addEventListener('visibilitychange', hide)
onBeforeUnmount(() => {
  hide()
  document.removeEventListener('visibilitychange', hide)
})
</script>
<template>
  <section class="patient-card" aria-label="电子就诊卡">
    <img src="/campus.svg" alt="" />
    <div class="card-head">
      <I name="CreditCard" />电子就诊卡
      <small class="care-proxy" v-if="delegated">家人代办</small>
    </div>
    <div class="holder">
      <div>
        <b>{{ reveal ? name : hiddenName }}</b>
        <span>卡号 {{ reveal ? number : hiddenNumber }}</span>
      </div>
      <button class="present-code" type="button" :disabled="h.offline" @click="open">
        <I name="QrCode" :size="20" />出示就诊码
      </button>
    </div>
    <div class="card-links">
      <button type="button" :aria-pressed="reveal" @click="toggle">
        {{ reveal ? '隐藏信息' : '显示卡号' }}
      </button>
      <RouterLink to="/profile">切换就诊人<I name="ChevronRight" :size="15" /></RouterLink>
    </div>
    <VisitCode
      v-if="issuing"
      :name="hiddenName"
      :number="hiddenNumber"
      :delegated="delegated"
      @close="issuing = false"
    />
  </section>
</template>
<style scoped>
.patient-card .card-head,
.holder,
.card-links {
  width: 100%;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.patient-card .care-proxy {
  padding: 2px 7px;
  font-size: 13px;
  color: var(--night-copy-amber, #693902);
  border-radius: 6px;
  background: var(--night-tint-amber, #ffefc1);
  font-weight: 650;
}
.holder {
  margin-top: 16px;
  justify-content: space-between;
}
.holder b {
  display: block;
  font-size: 21px;
  color: white;
}
.holder > div {
  overflow-wrap: anywhere;
  min-width: 0;
  flex: 1 1 90px;
}
.holder span {
  font-size: 14px;
  font-variant-numeric: tabular-nums;
}
.present-code {
  color: var(--night-copy-mint, #005c53);
  background: var(--night-surface, white);
  border-radius: 10px;
  padding: 0 11px;
  font-weight: 620;
  min-height: 44px;
}
.card-links {
  justify-content: space-between;
  margin: 10px 0 -10px;
}
.card-links button,
.card-links a {
  font-size: 14px;
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  font-weight: 570;
}
.patient-card img {
  opacity: 0.22 !important;
}
@media (max-width: 900px) {
  .patient-card .holder {
    margin-top: 5px;
  }
  .patient-card .card-links {
    margin-top: 0;
  }
}
@media print {
  .patient-card {
    display: none;
  }
}
</style>

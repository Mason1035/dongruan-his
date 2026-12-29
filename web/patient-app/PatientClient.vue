<script setup lang="ts">
import { defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useHis } from '../src/store'
import Login from '../src/views/Login.vue'
import Register from '../src/views/Register.vue'
import { nativeReady, sendNative } from './native'

const Portal = defineAsyncComponent(() => import('../src/views/PatientPortal.vue'))
const Visit = defineAsyncComponent(() => import('./PatientVisit.vue'))
const Cashier = defineAsyncComponent(() => import('../src/views/Cashier.vue'))
const Assistant = defineAsyncComponent(() => import('../src/views/Assistant.vue'))
const h = useHis()
const route = useRoute()
const router = useRouter()
const login = ref<InstanceType<typeof Login>>()
const secondary = location.hostname === 'dongruanyun.xyz'

watch(() => h.data?.actor.role, role => {
  if (role && role !== 'PATIENT') h.reset()
  if (!role && route.path !== '/patient') void router.replace('/patient')
})

function back() {
  if (document.querySelector('.el-message-box')) {
    ElMessageBox.close()
    return true
  }
  if (history.state?.drPatientLayer > 0) {
    history.back()
    return true
  }
  const close = Array.from(document.querySelectorAll<HTMLElement>('.el-dialog__headerbtn, .el-drawer__close-btn'))
    .reverse().find(el => el.getClientRects().length > 0)
  if (close) { close.click(); return true }
  if (login.value?.backToLogin()) return true
  if (h.data && route.path !== '/patient') {
    void router.replace('/patient')
    return true
  }
  return false
}
onMounted(() => { window.patientBack = back })
onBeforeUnmount(() => { delete window.patientBack })
</script>

<template>
  <section v-if="h.loading || h.error" class="app-start" role="status">
    <img src="/mark.svg" width="58" height="58" alt="" />
    <h1>{{ h.error ? '暂时无法连接医院' : '东软云医院' }}</h1>
    <p>{{ h.error ? '请检查网络连接，或切换到医院的另一个服务地址。' : '正在连接患者服务…' }}</p>
    <template v-if="h.error">
      <button class="primary" @click="h.init()">重新连接</button>
      <button v-if="nativeReady" class="link" @click="sendNative('switch')">
        {{ secondary ? '切换到主线路' : '切换到备用线路' }}
      </button>
    </template>
  </section>
  <Login v-else-if="!h.data" ref="login" />
  <template v-else-if="h.data.actor.role === 'PATIENT'">
    <Portal :key="h.sessionNumber" brand="东软云医院" />
    <Visit v-if="h.detailId" :key="h.detailId" />
    <Register v-if="h.show === 'register'" />
    <Cashier v-if="h.checkout" />
    <Assistant v-if="h.show === 'assistant'" />
  </template>
</template>

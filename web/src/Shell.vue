<script setup lang="ts">
import { computed, watch, defineAsyncComponent, onBeforeUnmount, onMounted } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElDialog, ElDrawer } from 'element-plus'
import { useHis, visible } from './store'
import AccountSettings from './views/AccountSettings.vue'
import MessageList from './views/MessageList.vue'
import { editRegistry } from './desk/workspace'
import { portal } from './api'
import Login from './views/Login.vue'
import Queue from './views/Queue.vue'
import Register from './views/Register.vue'
import Encounter from './views/Encounter.vue'
import Assistant from './views/Assistant.vue'
const Workspace = defineAsyncComponent(() => import('./desk/Workspace.vue'))
const Cashier = defineAsyncComponent(() => import('./views/Cashier.vue'))
const PatientPortal = defineAsyncComponent(() => import('./views/PatientPortal.vue'))
const h = useHis(), route=useRoute(), router=useRouter()
const edits=editRegistry()
function leaving(event: BeforeUnloadEvent){
  if (edits.active().length) {event.preventDefault();event.returnValue=''}
}
onMounted(()=>window.addEventListener('beforeunload',leaving))
onBeforeUnmount(()=>window.removeEventListener('beforeunload',leaving))
onBeforeRouteLeave(()=>edits.allow())
const allowed = computed(() => visible(h.role))
const page = computed(() => allowed.value.find(n => n.key === route.params.page) || allowed.value[0]!)
watch(
  () => [route.path, h.sessionNumber, h.data?.actor.role],
  () => {
    if (!h.data) {
      const name = portal === 'patient' ? '患者服务' : portal === 'admin' ? '管理中心' : portal === 'workbench' ? '医护工作台' : '门诊服务'
      document.title = name + ' · 东软云医疗'
    } else {
      document.title = page.value.label + ' · 东软云医疗'
      if (!allowed.value.some((n) => n.key === route.params.page)) router.replace('/' + page.value.key)
    }
  },
  { immediate: true },
)
watch(
  () => [page.value.key, h.day],
  () => {
    if (page.value.key === 'home' && h.day > h.today && !h.pending) h.pickDay(h.today)
  },
)
</script>
<template>
  <section v-if="h.loading || h.error" class="waiting">
    <img src="/mark.svg" width="48" alt="" />
    <h1>东软云医疗</h1>
    <p>{{ h.error || '正在载入门诊工作台…' }}</p>
    <button v-if="h.error" class="primary" @click="h.init()">重新连接</button>
  </section>
  <Login v-else-if="!h.data" />
  <div v-else :key="h.sessionNumber">
    <PatientPortal v-if="portal === 'patient'" />
    <Workspace v-else :page="page" :allow="edits.allow" />
    <Register v-if="h.show === 'register'" />
    <Cashier v-if="h.checkout" />
    <Encounter v-if="h.detailId" :key="h.detailId" />
    <Assistant v-if="h.show === 'assistant'" />
    <ElDialog
      :model-value="h.show === 'search'"
      title="搜索就诊记录"
      width="780"
      destroy-on-close
      @close="h.show = ''"
    >
      <Queue v-if="h.show === 'search'" search-only />
    </ElDialog>
    <ElDrawer
      :model-value="h.show === 'notifications'"
      title="工作消息"
      size="min(410px, 100vw)"
      @close="h.show = ''"
    >
      <MessageList v-if="h.show === 'notifications'" />
    </ElDrawer>
    <ElDialog
      :model-value="h.show === 'identity'"
      title="我的账号"
      width="500"
      destroy-on-close
      @close="h.show = ''"
    >
      <AccountSettings :allow="edits.allow" v-if="h.show === 'identity'" />
    </ElDialog>
  </div>
</template>

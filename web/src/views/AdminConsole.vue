<script setup lang="ts">
import { defineAsyncComponent } from 'vue'
import { useHis, type Nav } from '../store'
import Management from './Management.vue'
defineProps<{ page: Nav }>()
const h = useHis()
const TemplateLibrary = defineAsyncComponent(() => import('./TemplateLibrary.vue'))
const CardReissue = defineAsyncComponent(() => import('./CardReissue.vue'))
const Operations = defineAsyncComponent(() => import('./Operations.vue'))
const AssistantAdmin = defineAsyncComponent(() => import('./AssistantAdmin.vue'))
</script>
<template>
  <Operations v-if="page.key==='insights'" />
  <TemplateLibrary v-else-if="page.key==='templates'" />
  <CardReissue v-else-if="page.key==='cards'" />
  <AssistantAdmin v-else-if="page.key==='assistant-config' && h.role==='ADMIN' && h.board.actor.account==='ROOT'" />
  <Management v-else-if="page.group==='综合管理' && page.key!=='assistant-config'" :section="page.key" :key="page.key"/>
  <p v-else class="warning" role="alert">此功能仅限具备授权的管理员使用。</p>
</template>

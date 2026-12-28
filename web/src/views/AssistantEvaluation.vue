<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { api } from '../api'
import { assistantBase, type AssistantDocument } from '../assistant'
import { useHis } from '../store'

interface Score {
  question: string; expected: string; found: string; previous?: string; correct: boolean; position: number
}
const props = defineProps<{draft?: AssistantDocument}>()
const h = useHis()
const busy = ref(false)
const error = ref('')
const scores = ref<Score[]>()
const failed = computed(() => scores.value?.filter(row => !row.correct) ?? [])
const regressed = computed(() => failed.value.filter(row => row.previous === row.expected))
const all = ref(false)
let stamp = 0
function reset() {
  stamp++
  scores.value = undefined
  error.value = ''
  all.value = busy.value = false
}
watch(() => props.draft, reset, {deep:true})
onBeforeUnmount(reset)
async function run() {
  if (busy.value || h.offline) return
  reset()
  const id = stamp
  busy.value = true
  try {
    const result = await api<Score[]>(assistantBase + (props.draft ? 'evaluate-draft' : 'evaluate'),
      props.draft ? {...props.draft, published:true, allowModel:false} : {})
    if (id !== stamp) return
    scores.value = result
    all.value = !failed.value.length && !props.draft
  } catch(e) {
    if (id === stamp) error.value = (e as Error).message
  } finally { if (id === stamp) busy.value = false }
}
</script>
<template>
  <section class="try-bench">
    <div class="ai-line">
      <b>{{draft ? '发布前检查' : '固定问题评测'}}</b>
      <button type="button" class="secondary" :disabled="busy||h.offline" @click="run">{{busy ? '评测中…' : draft ? '试算发布影响' : '运行本地评测'}}</button>
    </div>
    <small>用覆盖挂号、报到、检查、取药和随访的常见问题核对首条引用。{{draft ? '在本地副本中试算，保留现有发布内容。' : '基于当前已发布的文档。'}}不会调用外部模型。</small>
    <p v-if="error" role="alert" class="ai-warn">{{error}}</p>
    <template v-if="scores">
      <div class="ai-line">
        <b role="status">首条命中 {{scores.length-failed.length}} / {{scores.length}}</b>
        <button type="button" class="link" @click="all=!all">{{all ? '只看未达标' : '查看全部'}}</button>
      </div>
      <p v-if="regressed.length" class="ai-warn">发布后可能有 {{regressed.length}} 项不再首条命中，请核对标题和关键词。</p>
      <p v-else-if="!all && !failed.length">当前测试集全部首条命中，仍需核对正文。</p>
      <ol v-if="all || failed.length">
        <li v-for="r in all?scores:failed" :key="r.question">
          <b>{{r.question}}</b>
          <small :class="{'ai-warn':!r.correct}">{{r.correct?'首条命中':r.position?'排在第 '+r.position+' 条':'未命中'}} · 预期「{{r.expected}}」</small>
          <small v-if="draft || !r.correct">{{draft?'原首条「'+r.previous+'」 → 试算':'实际'}}首条「{{r.found}}」</small>
        </li>
      </ol>
    </template>
  </section>
</template>
<style scoped>
.try-bench{background:var(--faint);padding:14px;border-radius:8px;display:grid;gap:8px;min-width:0}
.try-bench ol{margin:0;padding-left:23px;max-height:370px;overflow:auto}
.try-bench li{padding:9px 0;border-top:1px solid var(--line);font-size:14px}
</style>

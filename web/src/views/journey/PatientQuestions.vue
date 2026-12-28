<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { formatTicket } from '../../appointments'
import type { Visit } from '../../types'
import { useHis } from '../../store'
import { links, topics, type PatientLink, type Suggestion, type Topic } from './patientGuide'

const props = defineProps<{
  step: Suggestion
  visits: Visit[]
  active?: Visit
  disabled: boolean
}>()
const emit = defineEmits<{
  jump: [target: PatientLink]
  ask: [text: string]
  pick: [id: number]
}>()
const h = useHis()
const manual = ref<Topic>()
const current = computed(() => topics.find(t => t.id === (manual.value || props.step.topic)) || topics[0])
const more = ref(false)
const questions = computed(() => more.value ? current.value.questions : current.value.questions.slice(0,4))
watch(() => [props.active?.id, props.step.topic] as const, (now, previous) => {
  if (now[0] !== previous[0] || now[1] !== previous[1]) manual.value = undefined
})
watch(current, () => { more.value = false })

function title(v: Visit) {
  const d = h.doctor(v.doctorId)
  return [v.visitDay === h.today ? '今天' : v.visitDay.slice(5), d?.department, d?.name, formatTicket(v.queueNo)].filter(Boolean).join(' · ')
}
</script>
<template>
  <section class="pg" aria-label="患者办事指引">
    <div class="pg-now" :class="{ urgent: step.urgent }" aria-label="当前就诊进度">
      <div class="pg-who" v-if="!h.offline">
        <I name="UserRound" :size="15" />
        <span>{{ h.board.actor.patientId === h.board.actor.ownerId ? '本人' : '代办' }} · {{ h.board.profile?.realName }}</span>
        <span v-if="visits.length === 1 && active">{{ title(active) }}</span>
      </div>
      <select v-if="visits.length > 1 && !h.offline" aria-label="选择本次就诊" :value="active?.id"
        @change="emit('pick', Number(($event.target as HTMLSelectElement).value))">
        <option v-for="v in visits" :value="v.id" :key="v.id">{{ title(v) }}</option>
      </select>
      <div aria-live="polite" aria-atomic="true">
        <h2>{{ step.title }}</h2>
        <p v-if="step.detail">{{ step.detail }}</p>
      </div>
      <button v-if="step.target" type="button" class="pg-go" :disabled="disabled" @click="emit('jump',step.target)">
        {{ links[step.target] }} <I name="ArrowRight" :size="17" />
      </button>
    </div>
    <slot />
    <h3>按就医步骤提问</h3>
    <div class="pg-steps" role="group" aria-label="就医步骤">
      <button v-for="topic in topics" :key="topic.id" :aria-pressed="current.id === topic.id"
        type="button" @click="manual = topic.id">{{ topic.label }}</button>
    </div>
    <div class="pg-samples" :aria-label="current.label + '常见问题'">
      <button v-for="text in questions" :key="text" :disabled="disabled" class="question" type="button" @click="emit('ask', text)">
        <span>{{ text }}</span><I name="ChevronRight" :size="16" />
      </button>
    </div>
    <button v-if="current.questions.length > 4" class="pg-more" type="button" :aria-expanded="more"
      @click="more = !more">{{ more ? '收起问题' : '更多' + current.label + '问题' }}<I :name="more ? 'ChevronUp' : 'ChevronDown'" :size="16" /></button>
  </section>
</template>
<style scoped>
.pg { --action-ink:var(--night-copy-mint,#006853); text-align:left; font-size:15px; line-height:1.55; }
.pg button, .pg select { min-height:44px; font:inherit; cursor:pointer }
.pg :is(button,select):focus-visible { outline:3px solid var(--action-ink);outline-offset:1px }
.pg button:disabled { opacity:.58;cursor:default }
.pg-now { border-radius:16px; background:var(--night-tint-mint,#e8f7f1); padding:14px 16px 7px }
.pg-now.urgent { background:var(--night-tint-amber,#fff2d9); --action-ink:var(--night-copy-amber,#86400e) }
.pg-who { display:flex;align-items:center;flex-wrap:wrap;gap:3px 6px;color:var(--action-ink);font-size:.88em }
.pg-who span+span { margin-left:auto }
.pg select { display:block;width:100%;margin-top:8px;border:1px solid var(--line);border-radius:9px; padding:5px 7px; color:var(--text);background:var(--night-well,white) }
.pg h2 { font-size:1.2em;line-height:1.4;color:var(--text);margin:9px 0 5px;letter-spacing:0 }
.pg p { color:var(--text);margin:0 }
.pg-go,.pg-more { display:flex; align-items:center; justify-content:center; gap:5px;color:var(--action-ink);padding:0 }
.pg .pg-go { font-weight:650 }
.pg h3 { font-size:1.02em; margin:19px 0 9px }
.pg-steps { display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:6px }
.pg-steps button { padding:4px 0; border-radius:9px; color:var(--text);background:var(--night-well,#f3f6f7);border:1px solid var(--line);white-space:nowrap }
.pg-steps button[aria-pressed=true] { background:var(--night-solid-brand,#00755f);color:#fff;border-color:transparent;font-weight:600 }
.pg-samples {margin-top:9px}
.pg .question { padding:11px 1px; color:var(--text);line-height:1.45;gap:8px; margin:0; background:transparent;border-bottom:1px solid var(--line);border-radius:0 }
.pg .question:hover { color:var(--action-ink);background:var(--night-tint-mint,#f2faf7) }
.pg .question svg { flex:none; color:var(--action-ink) }
.pg-more {margin:2px auto}
:global(html.care-large .assistant .pg) {font-size:18px}
@media(max-width:359px){
  .pg-now {padding:11px 12px 5px}
  .pg-steps {gap:5px}
  :global(html.care-large .assistant .pg-steps button) {font-size:17px}
}
@media(max-width:300px){ .pg-steps {grid-template-columns:repeat(2,minmax(0,1fr))} }
</style>

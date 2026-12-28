<script setup lang="ts">
import { ref } from 'vue'
import { api, ApiFailure } from '../api'

const p = defineProps<{ ticket: string; disabled: boolean }>()
const state = ref<'ask'|'choose'|'busy'|'done'|'expired'>('ask')
const error = ref('')
const reasons = [
  ['UNCLEAR', '没看懂'], ['INCOMPLETE', '缺少步骤'], ['UNRELATED', '答非所问'], ['OTHER', '其他原因'],
] as const
async function submit(reason?: string) {
  if (p.disabled || !navigator.onLine || !['ask','choose'].includes(state.value)) return
  state.value = 'busy'
  error.value = ''
  try {
    await api('/help/feedback', { ticket:p.ticket, useful:!reason, reason })
    state.value = 'done'
  } catch(e) {
    if (e instanceof ApiFailure && e.status === 409) state.value = 'expired'
    else {
      error.value = '反馈暂未确认，请稍后再试。'
      state.value = reason ? 'choose' : 'ask'
    }
  }
}
</script>
<template>
  <div class="guide-vote" role="group" aria-label="评价这次回答">
    <template v-if="state === 'ask'">
      <button :disabled="disabled" @click="submit()">有帮助</button>
      <button :disabled="disabled" @click="state='choose'">没解决</button>
    </template>
    <template v-else-if="state === 'choose'">
      <small>哪里需要改进？只提交选项。</small>
      <button v-for="[key,label] in reasons" :key="key" :disabled="disabled" @click="submit(key)">{{ label }}</button>
      <button @click="state='ask'">取消</button>
    </template>
    <small v-else role="status">{{ state === 'busy' ? '正在提交…' : state === 'expired' ? '本次反馈已提交或已过期' : '谢谢你的反馈' }}</small>
    <small v-if="error" role="alert">{{error}}</small>
  </div>
</template>
<style scoped>
.guide-vote{display:flex;flex-wrap:wrap;gap:0 12px;align-items:center;border-top:1px solid var(--line);margin-top:6px}
.guide-vote small{width:100%;line-height:1.5;padding:8px 0;color:var(--mid)}
.guide-vote button{min-height:44px;font-size:.92em;font-weight:550;color:var(--night-copy-mint,#006853);padding:0 2px}
.guide-vote button:disabled{opacity:.6}
.guide-vote button:focus-visible{outline:2px solid currentColor}
</style>

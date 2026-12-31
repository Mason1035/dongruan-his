<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { maskLoginNumber } from '../identity'

const props = defineProps<{ id: string; optional?: boolean; optionalHint?: string; disabled?: boolean }>()
const mobile = defineModel<string>({ required: true })
const input = ref<HTMLInputElement>()
const editing = ref(false)
const touched = ref(false)
const valid = computed(() => /^1[3-9][0-9]{9}$/.test(mobile.value))
const invalid = computed(() => !valid.value && (!props.optional || !!mobile.value)
  && (touched.value || mobile.value.length >= 11))
const masked = computed(() => valid.value && !editing.value)
async function edit() {
  const reveal = masked.value
  editing.value = true
  if (reveal) {
    await nextTick()
    if (editing.value) input.value?.select()
  }
}
</script>
<template>
  <div class="mobile-number">
    <label :for="id">模拟手机号<span v-if="optional">（{{ optionalHint || '选填' }}）</span></label>
    <input
      :id="id" ref="input" type="tel" inputmode="numeric" autocomplete="off"
      :value="masked ? maskLoginNumber(mobile) : mobile"
      :pattern="masked ? undefined : '1[3-9][0-9]{9}'"
      :aria-invalid="invalid" :aria-describedby="invalid ? id + '-error' : undefined"
      :disabled="disabled" :required="!optional"
      placeholder="11 位虚构号码" title="请输入 11 位中国大陆手机号"
      @input="mobile = ($event.target as HTMLInputElement).value"
      @focus="edit" @blur="editing = false; touched = true"
    />
    <p v-if="invalid" :id="id + '-error'" role="alert">请输入 11 位中国大陆手机号，以 13 至 19 开头。</p>
  </div>
</template>
<style scoped>
.mobile-number { display: grid; min-width: 0; gap: 8px; }
.mobile-number label { display: block; font-weight: 550; color: var(--text); }
label span { font-weight: 400; color: var(--mid); }
input {
  width: 100%;
  min-width: 0;
  padding: 0 12px;
  min-height: 45px;
  font-size: 16px;
  font-variant-numeric: tabular-nums;
  border: 1px solid var(--night-edge, #cedbe0);
  border-radius: 9px;
}
input:focus-visible { border-color: var(--teal); box-shadow: 0 0 0 2px var(--mint); }
input[aria-invalid='true'] { border-color: var(--red); }
p { margin: 0; color: var(--red); font-size: max(13px, .9em); line-height: 1.6; }
</style>

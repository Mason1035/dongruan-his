<script setup lang="ts">
import { computed, ref, useId } from 'vue'
import { useHis } from '../store'
import { readIdentity } from '../identity'

const h = useHis()
const value = defineModel<string>({ required: true })
const hint = useId()
const editing = ref(false)
const touched = ref(false)
const result = computed(() => readIdentity(value.value, h.today))
const invalid = computed(() => 'error' in result.value && (value.value.length >= 18 || touched.value))
</script>

<template>
  <div class="identity-number">
    <label>居民身份证号码
      <input
        v-model="value"
        type="text"
        :class="{ concealed: value && !editing }"
        :aria-describedby="hint"
        :aria-invalid="invalid"
        autocomplete="off"
        autocapitalize="characters"
        :spellcheck="false"
        required
        maxlength="32"
        placeholder="请输入18位身份证号码"
        @focus="editing = true"
        @blur="editing = false; touched = true"
      />
    </label>
    <div :id="hint" class="id-check" role="status">
      <span v-if="!('error' in result)" class="verified">
        <I name="CheckCircle2" :size="15" /> 格式正确 · {{ result.gender }} · {{ result.age }} 岁
      </span>
      <span v-else-if="invalid" class="danger">{{ result.error }}</span>
      <span>请使用虚构号码。仅保存摘要，用于防止重复建卡和登录核对。</span>
    </div>
  </div>
</template>

<style scoped>
.identity-number { min-width: 0; }
.identity-number input { font-variant-numeric: tabular-nums; min-height: 44px; }
.concealed { -webkit-text-security: disc; }
.id-check { margin-top: 6px; color: var(--mid); font-size: max(13px, .9em); line-height: 1.5; }
.id-check span { display: block; }
.id-check .verified { display: flex; align-items: center; gap: 4px; font-weight: 600; color: var(--teal-dark); }
</style>

<script setup lang="ts">
import { computed } from 'vue'
import type { ChartFields } from '../../types'
const fields=defineModel<ChartFields|null>()
const p=defineProps<{readonly:boolean}>()
const labels:Record<keyof ChartFields,string>={
  pastHistory:'既往史',personalHistory:'个人史',familyHistory:'家族史',exam:'体格检查',
  auxiliary:'辅助检查',preliminary:'初步判断',diagnosisCode:'诊断编码（ICD-10）',
}
const empty:ChartFields={pastHistory:'',personalHistory:'',familyHistory:'',exam:'',auxiliary:'',preliminary:'',diagnosisCode:''}
const names=Object.keys(labels) as (keyof ChartFields)[]
const count=computed(()=>names.filter(k=>fields.value?.[k]?.trim()).length)
function update(k:keyof ChartFields,event:Event){
  if(p.readonly)return
  const raw=(event.target as HTMLInputElement).value
  fields.value={...empty,...fields.value,[k]:k==='diagnosisCode'?raw.toUpperCase():raw}
}
</script>
<template>
<details v-if="!readonly || count" class="extra-chart">
  <summary>病史与检查记录 <small>{{count}} / 7 项已填</small></summary>
  <div class="field-layout">
    <template v-for="k of names" :key="k">
      <label v-if="!readonly || fields?.[k]">{{labels[k]}}
        <input v-if="k==='diagnosisCode'" :value="fields?.[k] || ''" @input="update(k,$event)"
               maxlength="16" placeholder="按病历填写，可留空" :readonly="readonly"/>
        <textarea v-else :value="fields?.[k]||''" :readonly="readonly" @input="update(k,$event)"
          rows="2" :maxlength="['exam','auxiliary'].includes(k)?800:500" />
      </label>
    </template>
  </div>
</details>
</template>
<style scoped>
.extra-chart{grid-column:1/-1;background:var(--paper);border:1px solid var(--line);border-radius:8px;padding:0 12px}
.extra-chart summary{font-weight:600;cursor:pointer;line-height:44px;color:var(--teal-dark)}
.extra-chart small{margin-left:6px;font-weight:400}
.field-layout{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(214px,100%),1fr));gap:12px;padding-bottom:12px}
.field-layout label{min-width:0;display:grid;gap:4px}
</style>

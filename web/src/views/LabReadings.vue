<script setup lang="ts">
import type { Reading } from '../types'
defineProps<{ requiredRow?: boolean }>()
const rows = defineModel<Reading[]>({ required: true })
</script>
<template>
  <div class="row">
    <strong>检验指标</strong
    ><button
      class="link last"
      type="button"
      :disabled="rows.length >= 20"
      @click="rows.push({ name: '', unit: '', value: '', low: '', high: '' })"
    >
      添加指标
    </button>
  </div>
  <p v-if="rows.length" class="hint">请录入课堂模拟数值。系统按填写的参考区间标记偏高和偏低。</p>
  <fieldset v-for="(r, index) in rows" :key="index" class="test-input">
    <legend>指标 {{ index + 1 }}</legend>
    <label>名称<input required maxlength="40" v-model.trim="r.name" /></label>
    <label>单位<input required maxlength="20" v-model.trim="r.unit" /></label>
    <label>测定值<input required inputmode="decimal" maxlength="20" v-model.trim="r.value" /></label>
    <button class="link danger" type="button" :disabled="requiredRow && rows.length === 1"
      @click="rows.splice(index, 1)">移除指标</button>
    <label>参考下限<input required inputmode="decimal" maxlength="20" v-model.trim="r.low" /></label>
    <label>参考上限<input required inputmode="decimal" maxlength="20" v-model.trim="r.high" /></label>
  </fieldset>
</template>
<style scoped>
.form fieldset.test-input {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  align-items: end;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 12px;
}
.test-input input,
.test-input label {
  min-width: 0;
  width: 100%;
}
.test-input legend {
  font-size: 14px;
  color: var(--mid);
  padding: 0 4px;
}
.test-input button {
  min-height: 44px;
}
</style>

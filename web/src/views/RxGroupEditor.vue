<script setup lang="ts">
import { ref } from 'vue'
import { useHis } from '../store'
import type { RxGroup, RxLine } from '../clinical'

const p = defineProps<{ group?: RxGroup; busy: boolean }>()
const emit = defineEmits<{ save: [value: RxGroup]; cancel: [] }>()
const h = useHis()
const line = (): RxLine => ({
  itemId: 0, quantity: 1, instruction: '', usage: { route: '', dose: '', frequency: '', days: undefined },
})
const form = ref<RxGroup>(p.group
  ? { ...p.group, lines: p.group.lines.map((item) => ({ ...item, usage: { ...item.usage } })) }
  : { title: '', revision: 0, lines: [line(), line()] })
</script>
<template>
  <form class="form group-editor" @submit.prevent="emit('save', form)">
    <p class="infobar">组合仅本工号可用。请使用模拟内容，勿填写患者信息。保存组合不会开立处方。</p>
    <label>组合名称<input v-model.trim="form.title" required maxlength="48" placeholder="例如，课堂组合一" /></label>
    <fieldset v-for="(item, index) in form.lines" :key="index" class="rx-line">
      <legend>第 {{ index + 1 }} 项</legend>
      <label class="drug-select">药品
        <select v-model.number="item.itemId" required>
          <option :value="0" disabled>请选择药品</option>
          <option v-for="drug in h.drugs" :key="drug.id" :value="drug.id"
            :disabled="form.lines.some((row, n) => n !== index && row.itemId === drug.id)">
            {{ drug.name }} · {{ drug.spec }} / {{ drug.unit }} {{ drug.manufacturer }}
          </option>
        </select>
      </label>
      <label>数量<input v-model.number="item.quantity" type="number" min="1" max="20" required /></label>
      <label>用法<input v-model.trim="item.usage.route" required maxlength="30" /></label>
      <label>单次用量<input v-model.trim="item.usage.dose" required maxlength="40" /></label>
      <label>使用频次<input v-model.trim="item.usage.frequency" required maxlength="40" /></label>
      <label>天数<input v-model.number="item.usage.days" type="number" min="1" max="365" required /></label>
      <label class="drug-note">备注<input v-model.trim="item.instruction" maxlength="160" /></label>
      <button v-if="form.lines.length > 2" type="button" class="link danger" @click="form.lines.splice(index, 1)">
        移除此项
      </button>
    </fieldset>
    <div class="buttonrow">
      <button type="button" class="link" :disabled="form.lines.length >= 8 || busy" @click="form.lines.push(line())">
        <I name="Plus" :size="16" />添加药品
      </button>
      <button type="button" class="secondary last" :disabled="busy" @click="emit('cancel')">取消</button>
      <button class="primary" :disabled="busy || !form.title || form.lines.some((item) => !item.itemId)">
        保存组合
      </button>
    </div>
  </form>
</template>
<style scoped>
.group-editor fieldset.rx-line {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  align-items: end;
  gap: 12px;
  padding: 12px;
  border-radius: 10px;
  border: 1px solid var(--line);
}
.rx-line legend { margin: 0; padding-inline: 5px; }
.rx-line input, .rx-line select { min-width: 0; width: 100%; }
.rx-line .drug-select, .rx-line .drug-note { grid-column: span 3; }
.group-editor .buttonrow { margin: 0; gap: 8px; }
@media (max-width: 520px) {
  .group-editor fieldset.rx-line { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .rx-line .drug-select, .rx-line .drug-note { grid-column: 1 / -1; }
  .group-editor .buttonrow button { min-height: 44px; }
}
</style>

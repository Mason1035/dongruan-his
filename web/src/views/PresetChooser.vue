<script setup lang="ts">
import { ref, computed } from 'vue'
import { api } from '../api'
import { useHis } from '../store'
import { describe, type Preset, type TemplateKind } from '../templates'
const props = defineProps<{ kind: TemplateKind }>()
const emit = defineEmits<{ apply: [value: Preset] }>()
const h = useHis(),
  rows = ref<Preset[]>([]),
  id = ref(0),
  open = ref(false),
  busy = ref(false),
  error = ref('')
const selection = computed(() => rows.value.find((x) => x.id === id.value))
const label = computed(() => (props.kind === 'NOTE' ? '病历模板' : '处方模板'))
async function load() {
  busy.value = true
  error.value = ''
  id.value = 0
  try {
    rows.value = (await api<Preset[]>('/templates?kind=' + props.kind)).filter((p) => p.enabled)
  } catch (e) {
    rows.value = []
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
function toggle() {
  open.value = !open.value
  if (open.value) void load()
}
async function fill() {
  const chosen = selection.value
  if (!chosen || busy.value) return
  busy.value = true
  try {
    const list = (await api<Preset[]>('/templates?kind=' + props.kind)).filter((p) => p.enabled)
    const latest = list.find((p) => p.id === chosen.id)
    if (!latest || latest.revision !== chosen.revision) {
      rows.value = list
      id.value = 0
      error.value = '模板已变更，请重新选择并核对。'
      return
    }
    emit('apply', latest)
    open.value = false
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="rx-preset">
    <button type="button" class="link" @click="toggle" :aria-expanded="open" :disabled="busy || h.busy">
      <I name="ClipboardList" :size="16" />{{ open ? '收起' : '使用' }}{{ label }}
    </button>
    <div v-if="open">
      <p v-if="error" role="alert" class="warn">
        {{ error }} <button type="button" class="link" @click="load">重新载入</button>
      </p>
      <p v-else-if="!rows.length" class="muted">
        {{ busy ? '正在读取…' : '当前没有启用的' + label + '，可在下方手动填写。' }}
      </p>
      <template v-if="rows.length"
        ><select v-model.number="id" :aria-label="label" :disabled="busy" @change="error = ''">
          <option :value="0" disabled>请选择{{ label }}</option>
          <option v-for="p in rows" :key="p.id" :value="p.id">{{ p.title }}</option>
        </select>
        <template v-if="selection">
          <p>{{ describe(selection, h.drugs) }}</p>
          <button type="button" class="secondary" :disabled="busy || h.busy" @click="fill">
            {{ kind === 'NOTE' ? '仅填入空白项' : '填入处方草稿' }}
          </button>
        </template></template
      >
    </div>
  </div>
</template>
<style scoped>
.rx-preset {
  min-width: 0;
}
.rx-preset > div {
  margin-top: 6px;
  border: 1px solid var(--night-edge, #d7e6eb);
  padding: 12px;
  border-radius: 10px;
  background: var(--night-well, #f4f9fa);
}
.rx-preset p {
  overflow-wrap: anywhere;
  white-space: pre-line;
  line-height: 1.65;
  margin: 8px 0;
}
.rx-preset select {
  width: 100%;
  min-width: 0;
  max-width: 100%;
  text-overflow: ellipsis;
}
</style>

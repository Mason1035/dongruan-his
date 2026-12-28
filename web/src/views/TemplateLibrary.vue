<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../api'
import { confirm, problem, success } from '../utils'
import { describe, type Preset, type TemplateKind, type CatalogDrug } from '../templates'

const drugs = ref<CatalogDrug[]>([]),
  presets = ref<Preset[]>([]),
  draft = ref<Preset>()
const busy = ref(false),
  loading = ref(false),
  error = ref(''),
  search = ref('')
const category = ref<TemplateKind>('NOTE')
const visible = computed(() =>
  presets.value.filter(
    (p) =>
      p.kind === category.value &&
      [p.title, describe(p, drugs.value)].join(' ').toLowerCase().includes(search.value.toLowerCase().trim()),
  ),
)
async function refresh() {
  loading.value = true
  try {
    const [all, catalog] = await Promise.all([
      api<Preset[]>('/templates'),
      api<CatalogDrug[]>('/admin/template-drugs'),
    ])
    presets.value = all
    drugs.value = catalog
    error.value = ''
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}
onMounted(refresh)
function switchTab(next: TemplateKind) {
  category.value = next
  search.value = ''
}
function open(item?: Preset) {
  if (item) {
    draft.value = JSON.parse(JSON.stringify(item))
    return
  }
  const base = { title: '', revision: 0, enabled: true }
  draft.value =
    category.value === 'NOTE'
      ? { ...base, kind: 'NOTE', fields: { complaint: '', history: '', advice: '' } }
      : {
          ...base,
          kind: 'RX',
          fields: {
            drugId: 0,
            quantity: 1,
            instruction: '',
            usage: { route: '', dose: '', frequency: '', days: 1 },
          },
        }
}
async function save(p: Preset, toggle = false) {
  if (busy.value) return
  busy.value = true
  try {
    if (
      toggle &&
      !(await confirm(
        '确认' + (p.enabled ? '停用' : '启用') + '「' + p.title + '」？已保存的病历和处方保持不变。',
        '模板状态',
      ))
    )
      return
    await api('/admin/templates', toggle ? { ...p, enabled: !p.enabled } : p, 'PUT')
    draft.value = undefined
    success('临床模板已更新')
    if (!toggle) search.value = ''
    await refresh()
  } catch (e) {
    problem(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section class="panel pad library">
    <header>
      <div class="switchbar" aria-label="模板类别">
        <button
          :class="{ picked: category === 'NOTE' }"
          :aria-pressed="category === 'NOTE'"
          @click="switchTab('NOTE')"
        >
          病历模板</button
        ><button
          :class="{ picked: category === 'RX' }"
          :aria-pressed="category === 'RX'"
          @click="switchTab('RX')"
        >
          处方模板
        </button>
      </div>
      <label class="finder"
        ><I name="Search" :size="16" /><input
          v-model="search"
          aria-label="检索模板"
          type="search"
          placeholder="模板名或内容"
      /></label>
      <button class="primary" @click="open()" :disabled="!!error || loading || busy">
        <I name="Plus" :size="16" />新建{{ category === 'NOTE' ? '病历' : '处方' }}模板
      </button>
      <button class="icon-btn" @click="refresh" aria-label="刷新模板" :disabled="loading || busy">
        <I name="RefreshCw" :size="16" />
      </button>
    </header>
    <p class="muted">
      {{
        category === 'NOTE'
          ? '医生只能将模板带入空白栏，诊断和过敏史须单独核实。'
          : '处方模板仅供教学。医生须确认诊断，再核对药品、用法用量及可用库存。'
      }}
    </p>
    <div role="alert" v-if="error" class="warning">{{ error }}</div>
    <div v-else-if="!visible.length" class="empty">
      <I name="ClipboardList" :size="30" />{{
        loading ? '正在载入…' : search ? '未找到匹配的模板' : '暂无模板，可从上方新建'
      }}
    </div>
    <ul v-else>
      <li v-for="p in visible" :key="p.id">
        <div class="preset-summary">
          <div class="row">
            <b>{{ p.title }}</b
            ><span class="tag" :class="{ DONE: p.enabled }">{{ p.enabled ? '已启用' : '已停用' }}</span
            ><small>第 {{ p.revision }} 版</small>
          </div>
          <p>{{ describe(p, drugs) }}</p>
        </div>
        <div class="row">
          <button class="secondary" :disabled="busy" @click="open(p)">编辑</button
          ><button class="link" :disabled="busy" @click="save(p, true)">
            {{ p.enabled ? '停用' : '启用' }}
          </button>
        </div>
      </li>
    </ul>
  </section>
  <ElDialog
    :model-value="!!draft"
    :close-on-click-modal="false"
    @close="draft = undefined"
    width="550px"
    :title="(draft?.id ? '编辑' : '新建') + (draft?.kind === 'NOTE' ? '病历' : '处方') + '模板'"
  >
    <form class="form preset-editor" v-if="draft" @submit.prevent="save(draft)">
      <label
        >模板名称<input
          v-model.trim="draft.title"
          required
          maxlength="48"
          placeholder="使用通用标题，请勿填写患者信息"
      /></label>
      <template v-if="draft.kind === 'NOTE'">
        <label>主诉<textarea v-model="draft.fields.complaint" rows="2" maxlength="500" /></label>
        <label>现病史<textarea v-model="draft.fields.history" rows="3" maxlength="1000" /></label>
        <label>处理意见<textarea v-model="draft.fields.advice" rows="3" maxlength="1000" /></label>
        <span class="muted">请至少填写一项，不要录入患者姓名、病历号或证件信息。</span>
      </template>
      <template v-else>
        <label
          >药品<select v-model.number="draft.fields.drugId" required>
            <option :value="0" disabled>选择药品和规格</option>
            <option v-for="d in drugs" :key="d.id" :value="d.id">
              {{ d.code }} · {{ d.name }} · {{ d.spec }} / {{ d.unit }} {{ d.manufacturer }}
            </option>
          </select></label
        >
        <div class="preset-pair">
          <label
            >处方数量<input v-model.number="draft.fields.quantity" type="number" min="1" max="20" required
          /></label>
          <label
            >天数<input v-model.number="draft.fields.usage.days" type="number" min="1" max="365" required
          /></label>
        </div>
        <label>用法<input v-model.trim="draft.fields.usage.route" maxlength="30" required /></label>
        <div class="preset-pair">
          <label>单次用量<input v-model.trim="draft.fields.usage.dose" maxlength="40" required /></label>
          <label>使用频次<input v-model.trim="draft.fields.usage.frequency" maxlength="40" required /></label>
        </div>
        <label>备注<input v-model.trim="draft.fields.instruction" maxlength="160" /></label>
      </template>
      <div class="row">
        <button type="button" class="secondary" @click="draft = undefined" :disabled="busy">取消</button>
        <button class="primary last" :disabled="busy || (draft.kind === 'RX' && !draft.fields.drugId)">
          {{ draft.id ? '保存修改' : '保存并启用' }}
        </button>
      </div>
    </form>
  </ElDialog>
</template>
<style scoped>
.library {
  min-width: 0;
  padding: clamp(16px, 2.1vw, 26px);
}
.library .preset-summary b {
  font-size: 16px;
}
.library li:last-child {
  padding-bottom: 0;
}
.library li .link {
  min-height: 38px;
  min-width: 54px;
}
.library li .row:last-child {
  gap: 10px;
}
@media (max-width: 640px) {
  .library header .switchbar {
    display: grid;
    grid-template-columns: 1fr 1fr;
    width: 100%;
  }
  .library header .primary {
    flex: 1;
  }
  .library li {
    gap: 10px;
  }
  .library li > .row:last-child {
    justify-content: flex-end;
    width: 100%;
  }
  .library button,
  .library li .link,
  .library .finder {
    min-height: 44px;
  }
  .library .switchbar button {
    min-height: 38px;
    font-size: 14px;
  }
}

.library header,
.library li {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.library header .finder {
  margin-left: auto;
  min-width: 150px;
}
.library .muted {
  margin: 15px 0 0;
  line-height: 1.7;
}
.library ul {
  list-style: none;
  margin: 18px 0 0;
  padding: 0;
}
.library li {
  padding: 20px 0;
  border-top: 1px solid var(--line);
  gap: clamp(10px, 2vw, 22px);
}
.library .preset-summary {
  flex: 1 1 240px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.library .preset-summary p {
  margin: 8px 0 0;
  color: var(--night-copy, #556577);
  line-height: 1.7;
  white-space: pre-line;
}
.library .preset-summary .row {
  flex-wrap: wrap;
}
.preset-pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.preset-editor select {
  max-width: 100%;
  text-overflow: ellipsis;
}
@media (max-width: 640px) {
  .library header .finder {
    margin: 0;
    width: 100%;
  }
  .preset-pair {
    grid-template-columns: 1fr;
  }
}
</style>

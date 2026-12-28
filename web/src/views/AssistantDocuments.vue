<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { api } from '../api'
import { guardEdit } from '../desk/workspace'
import AssistantImport from './AssistantImport.vue'
import AssistantHistory from './AssistantHistory.vue'
import AssistantEvaluation from './AssistantEvaluation.vue'
import { useHis } from '../store'
import { assistantBase, type Library, type AssistantDocument } from '../assistant'
import { success, confirm } from '../utils'

const h = useHis()
const emit = defineEmits<{ changed: []; try: [query: string] }>()
const library = ref<Library>()
const editing = ref<AssistantDocument>()
const history = ref<number>()
const importing = ref(false)
let original = ''
const hasChanges = () => !!editing.value && JSON.stringify(editing.value) !== original
guardEdit({ scope: 'assistant-config', label: () => '知识文档', dirty: hasChanges })
async function cancelEdit() {
  if (hasChanges() && !await confirm('将放弃尚未保存的文档内容。', '退出编辑', '放弃并返回')) return
  editing.value = undefined
  error.value = ''
}
async function imported() {
  importing.value = false
  search.value = ''
  emit('changed')
  await load()
}
const search = ref('')
const error = ref('')
const editingBusy = ref(false)
const loading = ref<string | null>(null)
const pending = computed(() => editingBusy.value || loading.value !== null)
let requestId = 0

async function load(page = 1) {
  const term = search.value.trim()
  if (editingBusy.value || term === loading.value) return
  history.value = undefined
  const request = ++requestId
  loading.value = term
  error.value = ''
  try {
    const result = await api<Library>(assistantBase + 'documents?page=' + page + '&query=' + encodeURIComponent(term))
    // A new search can overtake the initial page, including when both end up with the same term.
    if (request === requestId) library.value = result
  } catch (e) {
    if (request === requestId) error.value = (e as Error).message
  } finally {
    if (request === requestId) loading.value = null
  }
}
function edit(item?: AssistantDocument) {
  error.value = ''
  editing.value = item ? { ...item } : { id: 0, revision: 0, title: '', keywords: '', body: '', published: false, allowModel: false }
  original = JSON.stringify(editing.value)
}
async function readText(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  const doc = editing.value
  if (!file || !doc || pending.value || doc.id || doc.body) return
  error.value = ''
  if (!/\.(md|txt)$/i.test(file.name) || file.size > 32 * 1024) {
    error.value = '请选择不超过 32 KB 的 TXT 或 Markdown 文本。'
    return
  }
  editingBusy.value = true
  try {
    // Read locally into a blank draft. Never render uploaded Markdown or send the file.
    const text = new TextDecoder('utf-8', {fatal: true}).decode(await file.arrayBuffer())
      .replace(/\r\n?/g, '\n').trim()
    if (!text || text.length > 6000 || text.includes('\0')) {
      error.value = '请检查正文内容，每篇需有 1 至 6000 字，超长文档请按办理事项分开。'
      return
    }
    doc.body = text
    doc.allowModel = false
  } catch {
    error.value = '无法读取，请将文件另存为 UTF-8 文本后重试。'
  } finally { editingBusy.value = false }
}
async function save(item: AssistantDocument, publish: boolean) {
  if (pending.value || h.offline) return
  editingBusy.value = true
  error.value = ''
  const data = { ...item, published: publish, allowModel: publish && item.allowModel }
  try {
    if (data.allowModel && !await confirm(
      '只有不含个人信息的公开办事说明才可用于外部整理。确认允许将命中片段提交给 DeepSeek？',
      '审核文档使用范围', '批准并发布')) return
    if (item.published && !publish && !await confirm('下架后，新的问答将不再使用此文档。','下架文档','确认下架')) return
    await api(assistantBase + 'documents', data, 'PUT')
    editing.value = undefined
    search.value = ''
    emit('changed')
    success(publish ? '服务文档已发布' : '已保存为草稿')
  } catch (e) { error.value = (e as Error).message; return }
  finally { editingBusy.value = false }
  await load()
}
onMounted(load)
</script>
<template>
  <section class="panel ai-card ai-docs">
    <AssistantImport v-if="importing" @back="importing = false" @imported="imported" />
    <template v-else>
    <div class="ai-line">
      <h2><I name="FileText" />{{ editing ? (editing.id ? '编辑文档' : '新增文档') : '服务知识库' }}</h2>
      <button v-if="editing" class="link" @click="cancelEdit" :disabled="pending">返回列表</button>
      <div v-else class="ai-actions">
        <button class="secondary" @click="edit()" :disabled="pending||h.offline"><I name="Plus" :size="16" />新增文档</button>
        <button class="primary" @click="importing = true" :disabled="pending||h.offline">批量导入</button>
      </div>
    </div>
    <form v-if="editing" class="ai-form" @submit.prevent="save(editing,true)">
      <fieldset :disabled="pending || h.offline">
        <label v-if="!editing.id && !editing.body">从本机导入正文
          <input type="file" accept=".txt,.md" @change="readText" />
          <small>仅在本机读取 UTF-8 文本，保存前可先修改。文件名不会上传。</small>
        </label>
        <label>标题<input v-model.trim="editing.title" maxlength="60" minlength="2" required placeholder="如，门诊自助打印" /></label>
        <label>关键词<input v-model="editing.keywords" maxlength="160" placeholder="可选，留空使用标题，可用空格分隔别称" /></label>
        <label>办事说明<textarea v-model="editing.body" maxlength="6000" rows="8" required placeholder="按段落填写办理条件、地点、步骤和例外情况。" /></label>
        <small>{{ editing.body.length }} / 6000 字　按换行和句子分段。请勿录入病历、个人信息或密钥。</small>
        <label class="ai-switch"><input type="checkbox" v-model="editing.allowModel" />
          <span><b>允许 DeepSeek 整理此文档</b><small>默认仅在本地检索。内容公开且经过审核后才能勾选。</small></span>
        </label>
        <AssistantEvaluation :draft="editing" />
        <div class="ai-actions">
          <button class="primary" type="submit">{{ editing.published ? '更新并发布' : '发布文档' }}</button>
          <button class="secondary" type="button" @click="save(editing,false)">{{editing.published ? '保存并下架' : '保存草稿'}}</button>
        </div>
      </fieldset>
    </form>
    <template v-else>
      <p v-if="library" class="ai-counts">已发布 {{library.published}} 篇文档，另有 {{library.manuals}} 条内置手册和 {{library.guides}} 条<RouterLink to="/knowledge" class="link">导诊知识</RouterLink>。</p>
      <form class="ai-search" @submit.prevent="load()">
        <input type="search" v-model="search" aria-label="查找文档" maxlength="60" placeholder="查找标题、关键词或正文" />
        <button class="secondary" :disabled="editingBusy || search.trim() === loading">查询</button>
      </form>
      <p v-if="loading !== null" role="status">正在查找服务文档…</p>
      <template v-if="library">
        <div v-for="doc in library.documents" :key="doc.id" class="ai-document">
          <div class="ai-line"><h3>{{ doc.title }}</h3><small>{{ doc.published ? '已发布' : '草稿' }} · v{{ doc.revision }}</small></div>
          <p>{{doc.body}}</p>
          <div class="ai-line ai-meta">
            <small>{{ doc.allowModel ? '已批准外部整理' : '仅本地' }}</small>
            <button v-if="doc.published" class="link" @click="emit('try',doc.title)" :disabled="pending || h.offline">试问</button>
            <button class="link" :aria-expanded="history === doc.id" @click="history = history===doc.id ? undefined : doc.id" :disabled="pending || h.offline">{{history===doc.id?'收起版本':'版本对比'}}</button>
            <button class="link" @click="edit(doc)" :disabled="pending">编辑</button>
            <button v-if="doc.published" class="link" :disabled="pending || h.offline" @click="save(doc,false)">下架</button>
          </div>
          <AssistantHistory v-if="history===doc.id" :id="doc.id" />
        </div>
        <p v-if="!library.total">没有匹配的文档，可更换关键词或新增文档。</p>
        <div v-if="library.total > library.size" class="ai-line">
          <button :disabled="pending||library.page===1" class="secondary" @click="load(library.page-1)">上一页</button>
          <span>{{library.page}} / {{ Math.ceil(library.total/library.size) }}</span>
          <button :disabled="pending||library.page*library.size>=library.total" class="secondary" @click="load(library.page+1)">下一页</button>
        </div>
      </template>
    </template>
    <p v-if="error" class="ai-warn" role="alert">{{error}}</p>
    </template>
  </section>
</template>

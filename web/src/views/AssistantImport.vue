<script setup lang="ts">
import { computed, ref, nextTick } from 'vue'
import { api } from '../api'
import { assistantBase } from '../assistant'
import { guardEdit } from '../desk/workspace'
import { batchProblem, parseKnowledge, type KnowledgeEntry } from '../knowledgeImport'
import { useHis } from '../store'
import { confirm, success } from '../utils'

const h = useHis()
const emit = defineEmits<{ back: []; imported: [] }>()
const text = ref('')
const items = ref<KnowledgeEntry[]>([])
const index = ref(0)
const current = computed(() => items.value[index.value])
const issue = computed(() => items.value.length ? batchProblem(items.value) : '')
const error = ref('')
const pending = ref(false)
const firstField = ref<HTMLInputElement>()
const dirty = () => !!(items.value.length || text.value.trim() || pending.value)
guardEdit({scope:'assistant-config', label: () => '知识库导入', dirty})

async function back() {
  if (pending.value) return
  if (!dirty() || await confirm('本批内容尚未写入知识库。返回会丢弃本次输入。', '退出批量导入', '放弃并返回')) emit('back')
}
async function preview(files?: File[]) {
  if (pending.value) return
  error.value = ''
  pending.value = true
  try {
    const result: KnowledgeEntry[] = []
    if (files) {
      if (files.length > 20 || files.reduce((n, f) => n + f.size, 0) > 256 * 1024)
        throw new Error('每批最多选择 20 个文件，合计不超过 256 KB。')
      for (const file of files) {
        if (!/\.(md|txt|markdown)$/i.test(file.name)) throw new Error('只支持 TXT 和 Markdown 文件。')
        const source = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
        result.push(...parseKnowledge(source))
      }
    } else result.push(...parseKnowledge(text.value))
    if (items.value.length + result.length > 20) throw new Error('每批最多导入 20 篇，已保留先前的预览。')
    index.value = items.value.length
    items.value.push(...result)
    if (!files) text.value = ''
  } catch (e) {
    error.value = e instanceof TypeError ? '读取失败，请使用 UTF-8 编码的纯文本。' : (e as Error).message
  } finally { pending.value = false }
  if (!error.value) {
    await nextTick()
    firstField.value?.focus({ preventScroll: true })
    firstField.value?.scrollIntoView({block:'nearest'})
  }
}
function loadFiles(e: Event) {
  const el = e.target as HTMLInputElement
  const files = Array.from(el.files || [])
  el.value = ''
  if (files.length) void preview(files)
}
async function remove() {
  if (!await confirm('将从本批预览移除「' + current.value?.title + '」。已保存的文档不受影响。', '移除文档', '移除')) return
  items.value.splice(index.value, 1)
  index.value = Math.max(0, Math.min(index.value, items.value.length - 1))
  error.value = ''
}
async function save(published: boolean) {
  if (pending.value || h.offline || issue.value || text.value.trim() || !items.value.length) return
  pending.value = true
  error.value = ''
  try {
    const count = items.value.length
    if (published && !await confirm('已核对全部 ' + count + ' 篇内容为公开知识，不含个人信息。发布后患者即可检索。'
      + '如需修改，可在知识文档中编辑或下架。', '批量发布知识', '确认发布')) return
    await api<number>(assistantBase + 'documents/import', { documents: items.value, published })
    items.value = []
    success(count + (published ? ' 篇知识已发布，可立即检索' : ' 篇文档已存为草稿'))
    emit('imported')
  } catch (e) { error.value = (e as Error).message }
  finally { pending.value = false }
}
</script>
<template>
  <section class="kb-import">
    <div class="ai-line">
      <h2><I name="FileText" />批量导入知识</h2>
      <button type="button" :disabled="pending" class="link" @click="back">返回列表</button>
    </div>
    <p>仅限已核对的办事说明或健康科普。导入后仅供本地检索，文件名不会上传。</p>
    <form class="ai-form" @submit.prevent>
      <fieldset :disabled="pending || h.offline">
        <div class="kb-source">
          <label class="upload">
            <input type="file" accept=".txt,.md,.markdown" multiple @change="loadFiles" />
            <I name="FileText" :size="17" />选择本机文件
          </label>
          <small>支持 UTF-8 编码的 TXT、Markdown，合计 ≤ 256 KB。用同级标题或单独一行 --- 分篇。每批最多 20 篇。</small>
          <label>或直接粘贴内容
            <textarea rows="3" maxlength="65000" v-model="text" placeholder="首行写标题，下一行写正文。也可直接粘贴整段文字。" />
          </label>
          <button type="button" class="secondary" :disabled="!text.trim()" @click="preview()">加入预览</button>
        </div>
        <template v-if="current">
          <div class="ai-line">
            <b>核对文档 · 共 {{ items.length }} 篇</b>
            <button type="button" class="link" @click="remove">移除当前篇</button>
          </div>
          <select v-model.number="index" aria-label="选择预览文档">
            <option v-for="(doc,i) in items" :key="i" :value="i">{{ i+1 }} · {{ doc.title || '待补充标题' }}</option>
          </select>
          <label>文档标题<input v-model="current.title" ref="firstField" maxlength="60" /></label>
          <label>检索关键词（可选）<input v-model="current.keywords" maxlength="160" placeholder="默认使用标题，也可补充别称" /></label>
          <label>知识正文<textarea v-model="current.body" rows="6" /></label>
          <small>{{ current.body.length }} / 6000 字　重复标题和不合规内容将整批退回，不覆盖原文档。</small>
          <p v-if="issue || text.trim()" role="alert" class="ai-warn">{{ issue || '请先把粘贴的内容加入预览或清空输入框。' }}</p>
          <div class="ai-actions">
            <button type="button" class="primary" :disabled="!!issue || !!text.trim()" @click="save(false)">全部存为草稿</button>
            <button type="button" class="secondary" :disabled="!!issue || !!text.trim()" @click="save(true)">审核并发布 {{ items.length }} 篇</button>
          </div>
        </template>
        <p v-if="pending" role="status">正在处理，请稍候…</p>
        <p v-if="error" role="alert" class="ai-warn">{{ error }}</p>
      </fieldset>
    </form>
  </section>
</template>
<style scoped>
.kb-import > p { margin-top: 8px }
.kb-source { display:grid; gap:10px; background:var(--faint); padding:14px; border-radius:8px; min-width:0 }
.kb-source .secondary { justify-self:end }
.kb-source .upload {
  position:relative; display:flex; align-items:center; justify-content:center; gap:6px; min-height:44px;
  background:var(--surface); color:var(--accent); border:1px dashed var(--night-edge,#8daacb);
  border-radius:6px; cursor:pointer; overflow:hidden;
}
.kb-source .upload:focus-within { outline:2px solid var(--accent); outline-offset:2px }
.kb-source input[type=file] { position:absolute; inset:0; opacity:0; cursor:pointer; height:100% }
.kb-import select { max-width:100%; text-overflow:ellipsis }
.kb-import fieldset { grid-template-columns:minmax(0,1fr) }
</style>

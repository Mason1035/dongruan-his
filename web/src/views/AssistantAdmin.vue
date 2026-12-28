<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { api, ApiFailure } from '../api'
import { useHis } from '../store'
import { assistantBase, type AssistantReply, type AssistantSettings } from '../assistant'
import { confirm, success } from '../utils'
import AssistantDocuments from './AssistantDocuments.vue'
import AssistantInsights from './AssistantInsights.vue'

const h = useHis()
const tab = ref<'config' | 'docs' | 'stats'>('config')
const opened = ref(false)
const settings = ref<AssistantSettings>()
const pending = ref(false)
const error = ref('')
const notice = ref('')
const draft = ref({ enabled: false, model: '', topK: 3 })
const action = ref<'KEEP' | 'REPLACE' | 'CLEAR' | 'SERVER'>('KEEP')
const secret = ref('')
const question = ref('')
const answer = ref<AssistantReply>()
const queryError = ref('')
const loading = ref(false)
const canEnable = computed(() => action.value === 'REPLACE' || action.value === 'SERVER'
  || (action.value === 'KEEP' && settings.value?.hasKey))
const dirty = computed(() => !!settings.value && (action.value !== 'KEEP' ||
  draft.value.model !== settings.value.model || draft.value.enabled !== settings.value.enabled
  || draft.value.topK !== settings.value.topK))
const status = computed(() => settings.value?.keyError ? '密钥不可用' : settings.value?.keySource === 'SERVER'
  ? '使用服务器预置密钥' : settings.value?.hasKey ? '已保存密钥' : '未配置密钥')
const examples = ['报告只出了一份怎么办？', '怎样核对本次实付？', '候补有号后能保留多久？']
function reset(data: AssistantSettings) {
  settings.value = data
  if (h.hello) h.hello.ai = data.enabled
  draft.value = { enabled: data.enabled, model: data.model, topK: data.topK }
  action.value = 'KEEP'
  secret.value = ''
  error.value = notice.value = ''
}
async function load() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try { reset(await api<AssistantSettings>(assistantBase + 'settings')) }
  catch (e) { error.value = (e as Error).message }
  finally { pending.value = false }
}
function changeKey() {
  secret.value = ''
  error.value = notice.value = ''
  if (!canEnable.value) draft.value.enabled = false
}
function showDocuments(target: 'docs' | 'stats') {
  // Do not leave a secret in a hidden form while editing public documents.
  if (action.value === 'REPLACE') {
    action.value = 'KEEP'
    changeKey()
  }
  if (target==='docs') opened.value=true
  tab.value = target
}
async function save() {
  if (!settings.value || pending.value || !dirty.value) return
  pending.value = true
  error.value = notice.value = ''
  try {
    if (action.value === 'CLEAR' && !await confirm(
      '停用外部生成并清除后台保存的接口密钥。服务器预置变量不会被删除。', '清除接口密钥', '确认清除')) return
    if (draft.value.enabled && (!settings.value.enabled || action.value !== 'KEEP') && !await confirm(
      '办事咨询仅提交获准片段。患者单次同意后，未命中的健康问题将发送给 DeepSeek。生成可能产生费用。', '启用 DeepSeek 整理', '确认启用')) return
    const result = await api<AssistantSettings>(assistantBase + 'settings', {
      ...draft.value, revision: settings.value.revision, keyAction: action.value,
      apiKey: action.value === 'REPLACE' ? secret.value.trim() : undefined,
    }, 'PUT')
    reset(result)
    answer.value = undefined
    success('已保存云医助手配置')
  } catch (e) {
    error.value = e instanceof ApiFailure ? e.message : '保存失败，请刷新后核对'
  } finally { pending.value = false; secret.value = '' }
}
async function probe() {
  if (!settings.value || pending.value || dirty.value) return
  pending.value = true
  error.value = notice.value = ''
  try {
    const result = await api<{ available: boolean; message: string }>(assistantBase + 'connection', {
      revision: settings.value.revision,
    })
    if (result.available) notice.value = result.message
    else error.value = result.message
  } catch (e) { error.value = (e as Error).message }
  finally { pending.value = false }
}
async function preview(text = question.value) {
  if (loading.value || !text.trim()) return
  question.value = text
  loading.value = true
  answer.value = undefined
  queryError.value = ''
  try { answer.value = await api<AssistantReply>(assistantBase + 'preview', {question: text.trim()}) }
  catch (e) { queryError.value = (e as Error).message }
  finally { loading.value = false }
}
onMounted(load)
onBeforeUnmount(() => { secret.value = '' })
</script>
<template>
  <div class="ai-admin">
    <div class="ai-top">
      <div class="ai-tabs">
        <button :aria-pressed="tab === 'config'" @click="tab='config'">模型设置</button>
        <button :aria-pressed="tab === 'docs'" @click="showDocuments('docs')" :disabled="pending">知识文档</button>
        <button :aria-pressed="tab === 'stats'" @click="showDocuments('stats')" :disabled="pending">问答分析</button>
      </div>
      <span v-if="settings" class="ai-status"><i></i>{{ settings.enabled ? '本地检索 + DeepSeek' : '本地检索' }}</span>
    </div>
    <div class="ai-grid">
      <section class="panel ai-card" v-show="tab === 'config'">
        <div class="ai-line">
          <h2><I name="Sparkles" />DeepSeek 接入</h2>
          <button class="link" :disabled="pending" @click="load"><I name="RefreshCw" :size="15"/>重新载入</button>
        </div>
        <form v-if="settings" class="ai-form" @submit.prevent="save" autocomplete="off">
          <fieldset :disabled="pending || h.offline">
            <div class="ai-line ai-key"><b>接口密钥</b><span>{{ status }}</span></div>
            <select aria-label="密钥操作" v-model="action" @change="changeKey">
              <option value="KEEP">{{ settings.hasKey ? '保留当前密钥' : '暂不配置，使用本地检索' }}</option>
              <option v-if="settings.canStoreKey" value="REPLACE">{{ settings.hasKey ? '更换密钥' : '填写密钥' }}</option>
              <option v-if="settings.hasServerKey && settings.keySource !== 'SERVER'" value="SERVER">使用服务器预置密钥</option>
              <option v-if="settings.hasKey || settings.keyError" value="CLEAR">清除密钥并停用生成</option>
            </select>
            <input v-if="action === 'REPLACE'" v-model="secret" aria-label="DeepSeek API Key" placeholder="输入 DeepSeek API Key"
              required type="password" autocomplete="new-password" maxlength="203" spellcheck="false" />
            <small v-if="settings.keyError" class="ai-warn">无法读取原密钥，请检查服务器保护密钥或重新配置。</small>
            <small v-if="!settings.canStoreKey" class="ai-warn">服务器未设置 HIS_RAG_MASTER_KEY，暂不能在网页保存密钥。</small>
            <small v-else>{{ settings.transientStore ? '本机演示重启后设置会重置。' : '密钥在服务端加密保存，保存后不再显示。' }}</small>
            <div class="ai-pair">
              <label>生成模型<select v-model="draft.model">
                <option v-for="id in settings.models" :key="id" :value="id">{{ id }}</option>
              </select></label>
              <label>检索条数上限<select v-model.number="draft.topK">
                <option v-for="n in 5" :key="n" :value="n">{{ n }} 条</option>
              </select></label>
            </div>
            <label class="ai-switch">
              <input type="checkbox" v-model="draft.enabled" :disabled="!canEnable" />
              <span><b>允许用户选择 DeepSeek 整理与健康问答</b>
                <small>健康问题优先查院内知识。未命中时，由患者逐次确认是否发送问题。关闭后仍可使用本地服务。</small>
              </span>
            </label>
            <div class="ai-actions">
              <button type="submit" class="primary" :disabled="!dirty || (action==='REPLACE' && !secret.trim())">保存配置</button>
              <button type="button" class="secondary" @click="probe" :disabled="!settings.hasKey || dirty">检测连接</button>
            </div>
          </fieldset>
          <small>检测仅查询已保存密钥的可用模型。{{dirty ? '请先保存本次修改。' : ''}}</small>
          <small v-if="settings.updatedAt">当前版本 {{ settings.revision }}　更新于 {{ settings.updatedAt.replace('T',' ').slice(0,16) }}</small>
        </form>
        <p v-else-if="pending" role="status">正在读取设置…</p>
        <p v-if="error" class="ai-warn" role="alert">{{error}}</p>
        <p v-if="notice" role="status">{{ notice }}</p>
      </section>
      <AssistantInsights v-if="tab === 'stats'" />
      <AssistantDocuments v-if="opened" v-show="tab === 'docs'" @changed="answer = undefined" @try="preview" />
      <aside class="panel ai-card ai-preview">
        <section v-if="tab === 'config'" class="import-entry">
          <h2><I name="BookOpen" />充实知识库</h2>
          <p>粘贴内容或批量导入 TXT、Markdown。发布后即可在院内检索。</p>
          <button class="secondary" :disabled="pending || h.offline" @click="showDocuments('docs')">
            管理与导入知识 <I name="ArrowRight" :size="16" />
          </button>
        </section>
        <h2><I name="Search" />检索预览</h2>
        <p>使用已发布的知识和已保存的设置，仅在本地检索。</p>
        <form @submit.prevent="preview()">
          <label>测试问题<textarea v-model="question" required rows="3" maxlength="240" placeholder="例如，过号后要重新挂号吗？" /></label>
          <button class="secondary" :disabled="loading || !question.trim() || h.offline">{{ loading ? '检索中…' : '查看匹配结果' }}</button>
        </form>
        <div v-if="answer" class="ai-answer" role="status">
          <b>{{answer.mode}}</b><p>{{answer.answer}}</p>
          <details v-for="r in answer.references" :key="r.title">
            <summary>{{ r.title }} · 第 {{r.section}} 段</summary>
            <small>{{ r.source }} {{r.revision ? 'v' + r.revision : ''}}</small><p>{{r.excerpt}}</p>
          </details>
        </div>
        <p v-if="queryError" role="alert" class="ai-warn">{{queryError}}</p>
        <div v-if="!answer" class="ai-examples">
          <b>常见问题</b>
          <button v-for="text in examples" :key="text" :disabled="loading||h.offline" @click="preview(text)">{{text}}<I name="ChevronRight" :size="15"/></button>
        </div>
        <div class="ai-rule"><I name="ShieldCheck" :size="18" />
          <small>办事咨询仅发送获准片段。健康科普只发送患者本次同意的问题，不附带账户、就诊记录或历史对话。</small>
        </div>
      </aside>
    </div>
  </div>
</template>
<style src="../css/assistant-admin.css"></style>

<style scoped>
.import-entry { display:grid; gap:10px; margin-bottom:18px; border-bottom:1px solid var(--line); padding-bottom:18px }
.ai-admin .ai-tabs { flex-wrap:wrap;gap:4px;max-width:100% }
.ai-tabs button {min-height:44px}
@media(max-width:420px){.ai-tabs button{font-size:14px;padding:8px 6px}}
</style>

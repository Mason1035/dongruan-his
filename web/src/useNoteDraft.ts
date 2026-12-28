import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiFailure, apiFor, portal, token } from './api'
import type { NoteDraft } from './clinical'
import type { Detail, Note } from './types'
import { confirm } from './utils'

// One instance per keyed encounter. Never put chart content in browser storage.
export function useNoteDraft(base: string) {
  const path = base + '/draft'
  const session = token()
  const draft = ref<Note>()
  const dirty = ref(false)
  const revision = ref(0)
  const needsWrite = ref(false)
  const writing = ref(false)
  const changed = ref(false)
  const savedAt = ref('')
  const error = ref('')
  const conflict = ref<'chart' | 'draft' | ''>('')
  const status = computed(() => {
    if (conflict.value === 'draft') return '其他页面已更改草稿。当前内容仍保留在本页，请核对后载入最新版本。'
    if (conflict.value === 'chart') return '正式病历已更新。下方保留原草稿，请比对新版后清除旧稿。'
    if (error.value) return error.value
    if (writing.value) return '正在保存草稿…'
    if (needsWrite.value) return '草稿等待保存…'
    return savedAt.value ? '草稿已保存 · ' + savedAt.value : '编辑后自动保存草稿，仅本工号可见。'
  })
  let timer = 0
  let inFlight: Promise<boolean> | undefined

  function synchronize(data: Detail, force = false) {
    const saved = data.draft
    const baseRevision = data.note?.revision || 0
    if (dirty.value && !force) {
      if (!writing.value && (saved?.revision || 0) > revision.value) conflict.value = 'draft'
      else if (baseRevision !== draft.value?.revision && conflict.value !== 'draft') conflict.value = 'chart'
      return
    }
    clearTimeout(timer)
    needsWrite.value = false
    changed.value = false
    revision.value = saved?.revision || 0
    conflict.value = ''
    error.value = ''
    savedAt.value = ''
    if (saved && saved.complaint !== null) {
      draft.value = {
        details: saved.details ? { ...saved.details } : null,
        complaint: saved.complaint,
        history: saved.history || '',
        allergy: saved.allergy || '',
        diagnosis: saved.diagnosis || '',
        advice: saved.advice || '',
        revision: saved.baseRevision,
        updatedAt: data.note?.updatedAt,
      }
      dirty.value = true
      savedAt.value = saved.updatedAt.slice(11, 19)
      if (saved.baseRevision !== baseRevision) conflict.value = 'chart'
    } else {
      draft.value = data.note
        ? { ...data.note, details: data.note.details ? { ...data.note.details } : null }
        : { complaint: '', history: '', allergy: '', diagnosis: '', advice: '', revision: 0 }
      dirty.value = false
    }
  }

  function payload() {
    const { complaint, history, allergy, diagnosis, advice, revision: baseRevision } = draft.value!
    return { details: draft.value!.details, complaint, history, allergy, diagnosis, advice, baseRevision, revision: revision.value }
  }

  function failure(e: unknown) {
    if (e instanceof ApiFailure && e.status === 409) conflict.value = 'draft'
    error.value = e instanceof Error ? e.message : '草稿尚未保存，请重试。'
  }

  async function write() {
    writing.value = true
    error.value = ''
    try {
      // If another keystroke arrives, post its snapshot only after learning the new server revision.
      while (needsWrite.value && !conflict.value && token() === session) {
        needsWrite.value = false
        const saved = await apiFor<NoteDraft>(session, path, payload(), 'PUT')
        revision.value = saved.revision
        savedAt.value = saved.updatedAt.slice(11, 19)
      }
      return !needsWrite.value && !conflict.value
    } catch (e) {
      needsWrite.value = true
      failure(e)
      return false
    } finally {
      writing.value = false
      inFlight = undefined
    }
  }

  function flush() {
    clearTimeout(timer)
    if (inFlight) return inFlight
    if (conflict.value || token() !== session) return Promise.resolve(false)
    if (!needsWrite.value) return Promise.resolve(true)
    inFlight = write()
    return inFlight
  }

  function markDirty() {
    dirty.value = true
    changed.value = true
    needsWrite.value = true
    clearTimeout(timer)
    timer = window.setTimeout(flush, 700)
  }

  async function clearDraft() {
    clearTimeout(timer)
    if (inFlight) await inFlight
    if (conflict.value === 'draft' || token() !== session) return false
    try {
      const d = await apiFor<NoteDraft>(session, path + '?revision=' + revision.value, undefined, 'DELETE')
      revision.value = d.revision
      needsWrite.value = false
      dirty.value = false
      savedAt.value = ''
      return true
    } catch (e) {
      failure(e)
      return false
    }
  }

  async function canClose() {
    if (!dirty.value || !changed.value || (await flush())) return true
    if (!(await confirm('本页的修改未同步，关闭会丢失这些修改。', '离开病历', '放弃本页修改'))) return false
    needsWrite.value = false
    return true
  }

  // Best effort when the browser leaves during the debounce window. A stale write is rejected by CAS.
  function leave() {
    if (inFlight || !needsWrite.value || conflict.value || session !== token()) return
    void fetch('/api' + path, {
      method: 'PUT', keepalive: true, credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'X-Session': session, 'X-Portal': portal },
      body: JSON.stringify(payload()),
    }).catch(() => {})
  }
  onMounted(() => window.addEventListener('pagehide', leave))
  onBeforeUnmount(() => {
    clearTimeout(timer)
    window.removeEventListener('pagehide', leave)
    leave()
  })

  return { draft, dirty, revision, writing, error, conflict, status, synchronize, markDirty, flush, clearDraft, canClose }
}

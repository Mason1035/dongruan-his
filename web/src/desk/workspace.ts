import { computed, inject, onBeforeUnmount, provide, ref, type InjectionKey, type Ref } from 'vue'
import { confirm } from '../utils'
import type { Nav } from '../store'

export interface Jump { key: string; term: string; state: string; id: number }
export interface Tab { key: string; label: string; icon: string; hint?: string; pinned?: boolean; dirty?: boolean }
export interface Guard { scope: string; label: () => string; dirty: () => boolean }
const changes: InjectionKey<Set<Guard>> = Symbol('unsaved changes')

// Guards live in the signed-in workspace, never in browser storage.
export function guardEdit(item: Guard) {
  const current = inject(changes, null)
  current?.add(item)
  onBeforeUnmount(() => current?.delete(item))
}
export function editRegistry() {
  const edits = new Set<Guard>()
  provide(changes, edits)
  const active = (keys?: string[]) => [...edits].filter(item =>
    (!keys || keys.includes(item.scope)) && item.dirty())
  async function allow(keys?: string[]) {
    const list = active(keys)
    return !list.length || confirm(list.map(item => item.label()).join('、') + ' 有尚未提交的内容。已同步的草稿会保留，其余输入将丢失。', '确认离开', '离开并放弃未提交内容')
  }
  return { active, allow }
}
export function storedKeys(key: string, allowed: Nav[]) {
  try {
    const items: unknown = JSON.parse(localStorage.getItem(key) || '[]')
    return Array.isArray(items) ? [...new Set(items.filter((x): x is string => typeof x === 'string' && allowed.some(n => n.key === x)))] : []
  } catch { return [] }
}
export function remember(key: string, value: unknown) {
  try { localStorage.setItem(key, JSON.stringify(value)) } catch { /* In-memory preferences still work. */ }
}
export function swap(keys: string[], key: string) {
  return keys.includes(key) ? keys.filter(k => k !== key) : [...keys, key]
}
export function useTabs(open: Ref<string[]>, pinned: Ref<string[]>, describe: (k: string) => Tab | undefined) {
  const closed = ref<string[]>([])
  function available(keys: string[]) {
    return keys.map(describe).filter((t): t is Tab => !!t)
  }
  const tabs = computed(() => available([...pinned.value.filter(k => open.value.includes(k)), ...open.value.filter(k => !pinned.value.includes(k))])
    .map(t => ({ ...t, pinned: pinned.value.includes(t.key) })))
  const latest = computed(() => available(closed.value).find(t => !open.value.includes(t.key)))
  function add(key: string) {
    if (describe(key) && !open.value.includes(key)) open.value.push(key)
    closed.value = closed.value.filter(k => k !== key)
  }
  function remove(keys: string[]) {
    const remove = keys.filter(k => !pinned.value.includes(k))
    closed.value = [...new Set([...remove, ...closed.value])].slice(0, 12)
    open.value = open.value.filter(k => !remove.includes(k))
  }
  return { tabs, latest, add, remove }
}

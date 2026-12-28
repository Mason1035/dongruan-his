<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { useHis } from '../../store'
import { confirm, requestKey } from '../../utils'
import { stamp } from '../../payments'
import { usePages, useRecords } from '../../records'
import ListPager from '../ListPager.vue'
import type { Supplier } from './supply'

const emit = defineEmits<{ purchase: [supplierId: number] }>()
const h = useHis()
const { records, refresh, busy, error } = useRecords<Supplier>(() => '/stock/suppliers')
const q = ref(''),
  status = ref('')
const matching = computed(() =>
  records.value.filter(
    (s) =>
      (!status.value || s.enabled === (status.value === 'on')) &&
      [s.code, s.name, s.contact, s.phone].join(' ').toUpperCase().includes(q.value.trim().toUpperCase()),
  ),
)
const { current, page, total, pages, reset } = usePages(matching)
watch([q, status], reset)
const blank = () => ({
  id: 0,
  code: '',
  name: '',
  contact: '',
  phone: '',
  enabled: true,
  revision: 0,
  requestKey: requestKey(),
})
const form = ref(blank()),
  editing = ref(false)
function edit(row?: Supplier) {
  form.value = { ...blank(), ...row }
  editing.value = true
}
async function save() {
  const { id, ...data } = form.value
  const path = '/stock/suppliers' + (id ? '/' + id : '')
  const ok = await h.act(path, data, id ? '供应商档案已更新' : '供应商已添加', id ? 'PUT' : 'POST')
  if (ok) {
    editing.value = false
    q.value = status.value = ''
    reset()
  }
  await refresh()
}
async function toggle(row: Supplier) {
  const verb = row.enabled ? '停用' : '启用'
  const note = row.enabled
    ? '停用后将暂停该供应商的新采购和待验收单入库。历史记录会保留。'
    : '启用后可继续采购和验收入库。'
  if (!(await confirm(row.name + '\n' + note, verb + '供应商', '确认' + verb))) return
  await h.act(
    '/stock/suppliers/' + row.id,
    {
      ...row,
      enabled: !row.enabled,
      requestKey: requestKey(),
    },
    '供应商已' + verb,
    'PUT',
  )
  await refresh()
}
</script>
<template>
  <div class="toolbar">
    <label class="finder"
      ><I name="Search" :size="17" />
      <input type="search" v-model="q" aria-label="检索供应商" placeholder="供应商名称、编码、联系人或电话" />
    </label>
    <select v-model="status" aria-label="供应商状态">
      <option value="">全部状态</option>
      <option value="on">已启用</option>
      <option value="off">已停用</option>
    </select>
    <button class="icon-btn" :disabled="busy" aria-label="刷新供应商" @click="refresh">
      <I name="RefreshCw" :size="16" />
    </button>
    <button class="primary last" @click="edit()"><I name="Plus" :size="17" />新增供应商</button>
  </div>
  <p v-if="error" class="warning" role="alert">
    {{ error }} <button class="link" @click="refresh">重试</button>
  </p>
  <div class="scroll" role="region" tabindex="0" aria-label="供应商档案列表">
    <table class="staff-table">
      <thead>
        <tr>
          <th>供应商 / 编码</th>
          <th>联系人</th>
          <th>联系电话</th>
          <th>最近更新</th>
          <th>状态</th>
          <th class="end">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="s in current" :key="s.id" class="staff-card">
          <td class="cell-head wrap">
            <b>{{ s.name }}</b
            ><small>{{ s.code }}</small>
          </td>
          <td data-label="联系人" class="wrap">{{ s.contact || '—' }}</td>
          <td data-label="联系电话">{{ s.phone || '—' }}</td>
          <td data-label="最近更新" class="cell-full">
            {{ stamp(s.updatedAt) }}<small>{{ s.updatedBy }}</small>
          </td>
          <td class="cell-status">
            <span class="tag" :class="{ green: s.enabled }">{{ s.enabled ? '已启用' : '已停用' }}</span>
          </td>
          <td class="cell-actions">
            <div class="actions">
              <button v-if="s.enabled" class="link" @click="emit('purchase', s.id)">新建采购单</button>
              <button class="link" @click="edit(s)">编辑</button>
              <button class="link" :class="{ danger: s.enabled }" :disabled="h.busy" @click="toggle(s)">
                {{ s.enabled ? '停用' : '启用' }}
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-if="!total && !error" class="empty" role="status">
    <I name="UsersRound" :size="30" />
    {{ busy ? '正在查询…' : records.length ? '没有匹配的供应商' : '新增供应商后，即可登记采购单。' }}
  </div>
  <ListPager v-model="page" :total="total" :pages="pages" />
  <ElDialog
    v-model="editing"
    :title="form.id ? '编辑供应商' : '新增供应商'"
    :width="460"
    :close-on-click-modal="false"
  >
    <form class="form" @submit.prevent="save">
      <label
        >供应商名称<input v-model.trim="form.name" required maxlength="64" placeholder="请填写虚构企业名称"
      /></label>
      <label
        >供应商编码<input
          v-model.trim="form.code"
          :disabled="!!form.id"
          required
          maxlength="24"
          pattern="[A-Za-z0-9][A-Za-z0-9._\-]{0,23}"
          placeholder="如 GYS001，保存后不可修改"
      /></label>
      <label
        >联系人<input v-model.trim="form.contact" maxlength="24" placeholder="选填，仅限虚构信息"
      /></label>
      <label
        >联系电话<input v-model.trim="form.phone" type="tel" maxlength="30" placeholder="选填，仅限模拟号码"
      /></label>
      <button class="primary" :disabled="h.busy || !form.name || !form.code">保存供应商</button>
    </form>
  </ElDialog>
</template>

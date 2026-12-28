<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useHis } from '../../store'
import { csv } from '../../utils'
import { usePages, useRecords } from '../../records'
import ListPager from '../ListPager.vue'
import type { Alert, CountTarget } from './supply'

const emit = defineEmits<{ count: [target: CountTarget] }>()
const h = useHis(),
  days = ref(30),
  q = ref(''),
  status = ref('')
const { records, refresh, error, busy } = useRecords<Alert>(() => '/stock/expiry?days=' + days.value)
const old = computed(() => records.value.filter((a) => a.daysLeft < 0).length)
const filtered = computed(() =>
  records.value.filter((a) => {
    if (status.value === 'expired' && a.daysLeft >= 0) return false
    if (status.value === 'active' && a.daysLeft < 0) return false
    return [a.name, a.spec, a.code, a.batchCode]
      .join(' ')
      .toUpperCase()
      .includes(q.value.trim().toUpperCase())
  }),
)
const { page, total, pages, current, reset } = usePages(filtered)
watch([q, status, days], reset)
const label = (days: number) =>
  days < 0 ? '已过期 ' + -days + ' 天' : days ? '剩余 ' + days + ' 天' : '今天到期'
function download() {
  csv('东软云医疗-效期预警-' + h.today, [
    ['药品编码', '名称', '规格', '批号', '有效期至', '效期状态', '批次实存', '单位'],
    ...filtered.value.map((a) => [
      a.code,
      a.name,
      a.spec,
      a.batchCode,
      a.expiresOn,
      label(a.daysLeft),
      a.quantity,
      a.unit,
    ]),
  ])
}
defineExpose({ refresh })
</script>
<template>
  <div class="toolbar">
    <label class="finder"
      ><I name="Search" :size="17" />
      <input v-model="q" type="search" aria-label="检索近效期批次" placeholder="药品名称、规格、编码或批号" />
    </label>
    <select v-model.number="days" aria-label="预警天数">
      <option v-for="n in [7, 30, 60, 90, 180, 365]" :key="n" :value="n">{{ n }} 天内到期</option>
    </select>
    <select v-model="status" aria-label="效期状态">
      <option value="">含已过期</option>
      <option value="active">仅未过期</option>
      <option value="expired">仅已过期</option>
    </select>
    <button class="icon-btn" :disabled="busy" aria-label="刷新近效期预警" @click="refresh">
      <I name="RefreshCw" :size="16" />
    </button>
    <button class="secondary last" :disabled="!!error || !total" @click="download">
      <I name="Download" :size="16" />导出预警表
    </button>
  </div>
  <p v-if="error" class="warning" role="alert">
    {{ error }} <button class="link" @click="refresh">重试</button>
  </p>
  <p v-else-if="records.length || !busy" class="expiry-note">
    <b>{{ records.length - old }} 批临期</b> · <b :class="{ overdue: old }">{{ old }} 批已过期</b>
    <span>仅统计仍有实存的批次。有效期当天仍可发药，过期后不可发药。</span>
  </p>
  <div class="scroll" role="region" tabindex="0" aria-label="近效期批次列表">
    <table class="staff-table">
      <thead>
        <tr>
          <th>药品 / 编码</th>
          <th>批号</th>
          <th>有效期至</th>
          <th>效期状态</th>
          <th>批次实存</th>
          <th class="end">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="a in current" :key="a.batchId" class="staff-card">
          <td class="cell-head wrap">
            <b>{{ a.name }}</b
            ><small>{{ a.code }} · {{ a.spec }}</small>
          </td>
          <td class="wrap" data-label="批号">{{ a.batchCode }}</td>
          <td data-label="有效期至">{{ a.expiresOn }}</td>
          <td class="cell-status">
            <span class="tag" :class="a.daysLeft < 0 ? 'red' : 'orange'">{{ label(a.daysLeft) }}</span>
          </td>
          <td data-label="批次实存">{{ a.quantity }} {{ a.unit }}</td>
          <td class="cell-actions">
            <div class="actions">
              <button class="link" @click="emit('count', { drugId: a.drugId, batchId: a.batchId })">
                盘点该批
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-if="!total && !error" class="empty" role="status">
    <I name="Clock3" :size="30" />{{ busy ? '正在查询…' : '没有匹配的预警批次' }}
  </div>
  <ListPager v-model="page" :total="total" :pages="pages" />
</template>
<style scoped>
.expiry-note {
  margin: 0 22px 16px;
  color: var(--mid);
  font-size: 13px;
  line-height: 1.8;
}
.expiry-note b {
  color: var(--orange);
  font-weight: 550;
}
.expiry-note b.overdue {
  color: var(--red);
}
.expiry-note span {
  margin-left: 12px;
}
@media (max-width: 768px) {
  .expiry-note {
    margin: 0 14px 12px;
  }
  .expiry-note span {
    display: block;
    margin-left: 0;
  }
}
</style>

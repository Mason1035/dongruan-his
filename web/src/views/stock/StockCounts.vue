<script setup lang="ts">
import { ref } from 'vue'
import { useHis } from '../../store'
import { stamp } from '../../payments'
import ListPager from '../ListPager.vue'
import { useStockPage, type Count, type CountTarget } from './supply'

const emit = defineEmits<{ count: [target: CountTarget] }>()
const h = useHis()
const changed = ref('false')
const { q, rows, total, page, pages, busy, error, refresh } = useStockPage<Count>('/stock/counts', () => ({
  changed: changed.value,
}))
defineExpose({ refresh })
</script>
<template>
  <div class="toolbar">
    <label class="finder">
      <I name="Search" :size="17" />
      <input
        v-model="q"
        type="search"
        maxlength="64"
        aria-label="检索盘点记录"
        placeholder="药品名称、编码、批号或经办人"
      />
    </label>
    <select v-model="changed" aria-label="盘点差异">
      <option value="false">全部盘点</option>
      <option value="true">只看有差异</option>
    </select>
    <button class="icon-btn" aria-label="刷新盘点记录" :disabled="busy" @click="refresh">
      <I name="RefreshCw" :size="16" />
    </button>
    <button class="primary last" :disabled="!h.drugs.length" @click="emit('count', { drugId: 0 })">
      <I name="ClipboardCheck" :size="17" />新建盘点
    </button>
  </div>
  <p v-if="error" role="alert" class="warning">
    {{ error }} <button class="link" @click="refresh">重试</button>
  </p>
  <div class="scroll" role="region" tabindex="0" aria-label="批次盘点记录">
    <table class="staff-table">
      <thead>
        <tr>
          <th>盘点时间 / 经办人</th>
          <th>药品 / 批号</th>
          <th>账面 → 实盘</th>
          <th>盘点结果</th>
          <th>盘点说明</th>
          <th class="end">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in rows" :key="r.id" class="staff-card">
          <td class="cell-full" data-label="盘点时间 / 经办人">
            {{ stamp(r.createdAt) }}<small>{{ r.actor }}</small>
          </td>
          <td class="cell-head wrap">
            <b>{{ r.name }}</b
            ><small>{{ r.code }} · {{ r.spec }}</small
            ><small>批号 {{ r.batchCode }}</small>
          </td>
          <td data-label="账面 → 实盘">
            {{ r.bookQty }} → <b>{{ r.countedQty }} {{ r.unit }}</b>
          </td>
          <td class="cell-status">
            <span class="tag" :class="r.delta < 0 ? 'orange' : r.delta > 0 ? 'blue' : 'green'">
              {{ r.delta === 0 ? '账实相符' : (r.delta > 0 ? '盘盈 +' : '盘亏 ') + r.delta }}
            </span>
            <small v-if="r.movementId">流水 #{{ r.movementId }}</small>
          </td>
          <td data-label="盘点说明" class="cell-full wrap">
            {{ r.reason }}<small>盘点 #{{ r.id }}</small>
          </td>
          <td class="cell-actions">
            <div class="actions">
              <button class="link" @click="emit('count', { drugId: r.drugId, batchId: r.batchId })">
                重新盘点
              </button>
            </div>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div v-if="!rows.length && !error" class="empty" role="status">
    <I name="ClipboardList" :size="30" />
    {{
      busy
        ? '正在查询…'
        : q || changed === 'true'
          ? '没有匹配的盘点记录'
          : '暂无盘点记录，可按药品批号登记实盘数量。'
    }}
  </div>
  <ListPager v-model="page" :total="total" :pages="pages" />
</template>

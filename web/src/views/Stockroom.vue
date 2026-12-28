<script setup lang="ts">
import EditorDialog from '../desk/EditorDialog.vue'
import { useGrid } from '../desk/grid'
import GridPick from '../desk/GridPick.vue'
import GridHead from '../desk/GridHead.vue'
import GridTools from '../desk/GridTools.vue'

import { computed, ref, watch } from 'vue'
import { useHis } from '../store'
import { addDay, money, requestKey, csv } from '../utils'
import { usableStock as usable, type Drug, type DrugBatch } from '../types'
import { drugMatches } from '../drugSearch'
import { api } from '../api'
import StockSuppliers from './stock/StockSuppliers.vue'
import StockPurchases from './stock/StockPurchases.vue'
import StockCounts from './stock/StockCounts.vue'
import StockCount from './stock/StockCount.vue'
import StockExpiry from './stock/StockExpiry.vue'
import type { CountTarget } from './stock/supply'

const sections = {
  inventory: ['在库药品', 'PillBottle', '库存'],
  purchases: ['采购入库', 'PackagePlus', '采购'],
  suppliers: ['供应商', 'UsersRound', '供应商'],
  counts: ['盘点记录', 'ClipboardCheck', '盘点'],
  expiry: ['近效期预警', 'Clock3', '效期'],
} as const
const section = ref<keyof typeof sections>('inventory')
const supplierId = ref<number>()
const countTarget = ref<CountTarget>()
const review = ref<{ refresh: () => unknown }>()
function switchTo(area: keyof typeof sections, supplier?: number) {
  supplierId.value = supplier
  section.value = area
}
function counted() {
  countTarget.value = undefined
  void review.value?.refresh()
}

type Mode = 'in' | 'out' | 'limit' | 'new' | 'lots'
const titles = {
  in: '药品入库',
  out: '药品出库',
  limit: '设置库存预警',
  new: '新建药品档案',
  lots: '批号与有效期',
}
const h = useHis()
const category = ref('')
const categories = computed(() => [...new Set(h.drugs.map(d => d.drugType).filter((t): t is string => !!t))].sort())
const query = ref(''),
  filter = ref('all'),
  page = ref(1)
const expiresSoon = (d: Drug) => d.quantity > d.expiredQty && d.expirationDate < addDay(h.today, 31)
const almostExpired = (d: Drug) => d.expiredQty > 0 || expiresSoon(d)
const low = (d: Drug) => usable(d) <= d.thresholdQty
const cards = computed(() => [
  { key: 'all', icon: 'PillBottle', label: '全部药品', total: h.drugs.length },
  { key: 'low', icon: 'PackageMinus', label: '低库存', total: h.low.length },
  {
    key: 'expiry',
    icon: 'Clock3',
    label: '30 天内到期或已过期',
    total: h.drugs.filter(almostExpired).length,
  },
  {
    key: 'reserved',
    icon: 'PackageOpen',
    label: '已预留药品',
    total: h.drugs.filter((d) => d.reservedQty > 0).length,
  },
])
const matching = computed(() =>
  h.drugs.filter((d) => {
    if (category.value && d.drugType !== category.value) return false
    if (!drugMatches(d, query.value)) return false
    if (filter.value === 'low') return low(d)
    if (filter.value === 'expiry') return almostExpired(d)
    if (filter.value === 'reserved') return !!d.reservedQty
    return true
  }),
)
const { rows: results,grid,sort,descending,only,picked,visible }=useGrid('Stockroom-'+h.role,matching,{
  name: {label:'药品名称 / 编码', value:d=>d.name},
  price: {label:'规格 / 单价', value:d=>d.priceFen},
  qty: {label:'实存 / 预留', value:d=>d.quantity, optional:true},
  usable: {label:'可用库存', value:d=>usable(d)},
  limit: {label:'预警值', value:d=>d.thresholdQty, optional:true},
  date: {label:'批次 / 近效期', value:d=>d.expirationDate}
},()=>[query.value,category.value,filter.value,h.day,section.value])
const visiblePage=computed(()=>results.value.slice((page.value-1)*12,page.value*12))
const pages = computed(() => Math.max(1, Math.ceil(results.value.length / 12)))
watch([query,category,filter,sort,descending,only], () => (page.value = 1))
watch(pages, (p) => (page.value = Math.min(p, page.value)))
function download(selectedOnly=false) {
  csv('东软云医疗-药库盘点-' + h.today, [
    [
      '编码',
      '名称',
      '规格',
      '生产厂家',
      '药品类别',
      '拼音简码',
      '单位',
      '单价（元）',
      '实存',
      '已缴费预留',
      '可用',
      '预警值',
      '批次数',
      '过期数量',
      '最近在库有效期',
    ],
    ...(selectedOnly?picked.value:results.value).map((d) => [
      d.code,
      d.name,
      d.spec,
      d.manufacturer ?? '',
      d.drugType ?? '',
      d.mnemonicCode ?? '',
      d.unit,
      (d.priceFen / 100).toFixed(2),
      d.quantity,
      d.reservedQty,
      usable(d),
      d.thresholdQty,
      d.batchCount,
      d.expiredQty,
      d.quantity > d.expiredQty ? d.expirationDate : '—',
    ]),
  ])
}
const blank = () => ({
  code: '',
  name: '',
  manufacturer: '',
  spec: '',
  unit: '盒',
  price: '',
  quantity: 0,
  thresholdQty: 20,
  expirationDate: '',
  batchCode: '',
})
const draft = ref(blank()),
  mode = ref<Mode>(),
  selected = ref<Drug>(),
  reason = ref(''),
  amount = ref(1)
const current = computed(() => h.drugs.find((d) => d.id === selected.value?.id))
const delta = computed(() => (mode.value === 'out' ? -amount.value : amount.value))
const after = computed(() => (current.value?.quantity ?? 0) + delta.value)
const batches = ref<DrugBatch[]>([])
const lot = ref('')
const loading = ref(false)
const error = ref('')
const activeLot = computed(() => batches.value.find((l) => l.code === lot.value))
const code = computed(() => (lot.value === '+' ? draft.value.batchCode.toUpperCase() : lot.value))
const adding = computed(() => delta.value > 0)
const issue = computed(() => {
  const d = current.value
  if (!d || loading.value || error.value) return '请先核对批次'
  if (
    !Number.isInteger(amount.value) ||
    !amount.value ||
    amount.value < 1 ||
    Math.abs(amount.value) > 10000 ||
    after.value > 1000000
  )
    return '每次调整 1 至 10000 个单位，实存上限为 100 万。'
  if (adding.value) {
    if (lot.value === '+') {
      if (!/^[A-Z0-9][A-Z0-9._-]{0,31}$/.test(code.value))
        return '填写批号，以字母或数字开头，可含英文句点、短横线和下划线。'
      if (batches.value.some((l) => l.code === code.value)) return '批号已存在，请直接选择该批次。'
      if (!draft.value.expirationDate || draft.value.expirationDate < h.today)
        return '请选择尚未过期的有效日期。'
    } else if (!activeLot.value || activeLot.value.expiresOn < h.today) return '请选择有效批次或新建批次。'
  } else {
    const chosen = activeLot.value
    if (chosen && chosen.quantity < -delta.value) return '所选批次实存不足，请调整数量或改用按效期出库。'
    if ((!chosen || chosen.expiresOn >= h.today) && usable(d) < -delta.value)
      return '可用库存不足，不能动用已缴费处方的预留量。'
  }
  return ''
})
function resetLot() {
  if (!adding.value) lot.value = ''
  else {
    const valid = batches.value.filter((b) => b.expiresOn >= h.today)
    lot.value = valid.length === 0 ? '+' : valid.length === 1 ? valid[0]!.code : ''
  }
}
watch(adding, resetLot)
let sequence = 0
async function loadLots(id: number) {
  const seq = ++sequence
  loading.value = true
  error.value = ''
  batches.value = []
  try {
    const rows = await api<DrugBatch[]>('/stock/' + id + '/batches')
    if (seq !== sequence) return
    batches.value = rows
    resetLot()
  } catch (e) {
    if (seq === sequence) error.value = (e as Error).message
  } finally {
    if (seq === sequence) loading.value = false
  }
}
let key = ''
function open(m: Mode, d?: Drug) {
  selected.value = d
  draft.value = blank()
  if (d) draft.value.thresholdQty = d.thresholdQty
  mode.value = m
  key = requestKey()
  reason.value = ''
  amount.value = 1
  if (d && m !== 'limit') void loadLots(d.id)
}
async function save() {
  if (!mode.value || mode.value === 'lots' || h.busy) return
  let ok = false
  if (mode.value === 'new') {
    const { price, ...fields } = draft.value
    const priceFen = Math.round(Number(price) * 100)
    ok = await h.act('/drugs', { ...fields, priceFen, requestKey: key }, '已建立药品档案')
    if (ok) {
      filter.value = 'all'
      category.value = ''
      query.value = fields.code.toUpperCase()
    }
  } else if (selected.value) {
    const base = '/stock/' + selected.value.id
    if (mode.value === 'limit') {
      ok = await h.act(
        base + '/threshold',
        { thresholdQty: draft.value.thresholdQty, previousQty: selected.value.thresholdQty },
        '已更新预警值',
        'PUT',
      )
    } else if (!issue.value && reason.value) {
      const why = { in: '入库', out: '出库' }[mode.value] + ' · ' + reason.value
      ok = await h.act(
        base,
        {
          delta: delta.value,
          reason: why,
          requestKey: key,
          batchCode: code.value || null,
          expirationDate: adding.value ? (activeLot.value?.expiresOn ?? draft.value.expirationDate) : null,
        },
        '库存已调整',
      )
    }
  }
  if (ok) mode.value = undefined
}
</script>
<template>
  <div class="stock-menu" role="group" aria-label="药库功能">
    <div class="switchbar">
      <button
        v-for="([label, icon, shortLabel], area) in sections"
        :key="area"
        :aria-label="label"
        :class="{ picked: section === area }"
        :aria-pressed="section === area"
        @click="switchTo(area)"
      >
        <I :name="icon" :size="15" /><span>{{ label }}</span
        ><span class="compact">{{ shortLabel }}</span>
      </button>
    </div>
  </div>
  <StockSuppliers v-if="section === 'suppliers'" @purchase="switchTo('purchases', $event)" />
  <StockPurchases
    v-else-if="section === 'purchases'"
    :supplier-id="supplierId"
    @suppliers="switchTo('suppliers')"
  />
  <StockCounts v-else-if="section === 'counts'" ref="review" @count="countTarget = $event" />
  <StockExpiry v-else-if="section === 'expiry'" ref="review" @count="countTarget = $event" />
  <template v-else>
    <div class="stock-metrics" aria-label="按药品库存筛选">
      <button
        v-for="c in cards"
        :key="c.key"
        :class="['metric-' + c.key, { selected: filter === c.key }]"
        :aria-pressed="filter === c.key"
        @click="filter = filter === c.key ? 'all' : c.key"
      >
        <i><I :name="c.icon" :size="19" /></i>
        <span
          >{{ c.label }}<b>{{ c.total }} <small>种</small></b></span
        >
      </button>
    </div>
    <div class="toolbar staff-toolbar-stock">
      <label class="finder"
        ><I name="Search" :size="17" /><input
          type="search"
          v-model="query"
          placeholder="药名、拼音简码、编码、规格或厂家"
          aria-label="筛选药品"
      /></label>
      <select v-if="categories.length" v-model="category" aria-label="药品类别">
        <option value="">全部类别</option>
        <option v-for="t in categories" :key="t" :value="t">{{ t }}</option>
      </select>
      <GridTools  :grid="grid"><button type="button" class="link" @click="download(true)">导出所选盘点表</button></GridTools>
      <button class="secondary" :disabled="!results.length" @click="download()">
        <I name="Download" :size="16" />导出盘点表
      </button>
      <button class="icon-btn" aria-label="刷新库存" @click="h.pickDay(h.day)">
        <I name="RefreshCw" :size="16" />
      </button>
      <button class="primary last" :disabled="h.restricted('DRUG_CREATE')" @click="open('new')"><I name="Plus" :size="17" />药品建档</button>
    </div>
    <div class="scroll" tabindex="0" role="region" aria-label="药库库存列表">
      <table :class="{'grid-fixed':grid.fixed}" class="grid-data inventory staff-table staff-stockroom">
        <thead>
          <tr>
            <GridHead :grid="grid" field="name" label="药品名称 / 编码" :page="visiblePage"/>
            <GridHead :grid="grid" field="price" label="规格 / 单价"/>
            <GridHead :grid="grid" field="qty" label="实存 / 预留"/>
            <GridHead :grid="grid" field="usable" label="可用库存"/>
            <GridHead :grid="grid" field="limit" label="预警值"/>
            <GridHead :grid="grid" field="date" label="批次 / 近效期"/>
            <th class="end">库存盘点</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="d in visiblePage" :key="d.id" class="staff-card">
            <td class="wrap cell-head"><GridPick  :grid="grid" :id="d.id" :label="d.name+d.code"/>
              <b>{{ d.name }}</b
              ><small>{{ d.code }} {{ d.mnemonicCode }} {{ d.drugType }}</small>
            </td>
            <td class="wrap" data-label="规格 / 单价">
              {{ d.spec }} · {{ money(d.priceFen) }}/{{ d.unit }}
              <small v-if="d.manufacturer" class="drug-maker">{{ d.manufacturer }}</small>
            </td>
            <td v-if="visible('qty')" data-label="实存 / 预留">
              {{ d.quantity }} <span class="muted">/ {{ d.reservedQty }}</span>
            </td>
            <td class="cell-status">
              <b>{{ usable(d) }}</b> {{ d.unit }}
              <small v-if="d.expiredQty" class="warn">已过期 {{ d.expiredQty }} {{ d.unit }}</small>
              <small v-else-if="low(d)" class="warn">低库存</small>
            </td>
            <td v-if="visible('limit')" data-label="预警值">
              <button class="limit" :aria-label="'修改' + d.name + '预警值'" @click="open('limit', d)">
                {{ d.thresholdQty }}<I name="ChevronDown" :size="13" />
              </button>
            </td>
            <td data-label="批次 / 近效期">
              <button class="link" @click="open('lots', d)" :aria-label="d.name + '批次明细'">
                {{ d.batchCount }} 批
              </button>
              <small :class="{ warn: expiresSoon(d) }"
                >{{ d.quantity > d.expiredQty ? d.expirationDate : '无有效库存'
                }}{{ expiresSoon(d) ? ' · 临期' : '' }}</small
              >
            </td>
            <td class="cell-actions">
              <div class="actions">
                <button class="link" :disabled="h.restricted('STOCK_ADJUST')" @click="open('in', d)">入库</button>
                <button class="link" :disabled="h.restricted('STOCK_ADJUST')||!d.quantity" @click="open('out', d)">出库</button>
                <button class="link" @click="countTarget = { drugId: d.id }">盘点</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <div v-if="!results.length" class="empty"><I name="PackageOpen" :size="32" />没有匹配的药品</div>
    <div class="pager">
      <span class="note">实时库存 · 已缴费待发药的数量计入预留</span>
      <span>共 {{ results.length }} 种</span>
      <button class="icon-btn" :disabled="page <= 1" aria-label="上一页" @click="page--">
        <I name="ChevronLeft" />
      </button>
      {{ page }} / {{ pages }}
      <button class="icon-btn" :disabled="page >= pages" aria-label="下一页" @click="page++">
        <I name="ChevronRight" />
      </button>
    </div>
  </template>
  <StockCount v-if="countTarget" :target="countTarget" @close="countTarget = undefined" @saved="counted" />
  <EditorDialog scope="pharmacy" :saving="h.busy" v-slot="{ close }"
    :model-value="!!mode"
    :title="mode ? titles[mode] : ''"
    :width="mode === 'new' ? 550 : 430"
    @close="mode = undefined"
  >
    <form v-if="mode === 'new'" @submit.prevent="save" class="form">
      <div class="split">
        <label
          >药品名称<input required maxlength="32" v-model.trim="draft.name" placeholder="填写药品通用名称"
        /></label>
        <label
          >药品编码<input
            required
            maxlength="24"
            minlength="2"
            pattern="[A-Za-z0-9][A-Za-z0-9_\-]{1,23}"
            v-model.trim="draft.code"
            placeholder="例如 CN0201"
        /></label>
        <label
          >规格<input required maxlength="32" v-model.trim="draft.spec" placeholder="例如 12 片 / 盒"
        /></label>
        <label
          >包装单位<input required maxlength="8" v-model.trim="draft.unit" placeholder="例如 盒"
        /></label>
        <label
          >零售单价（元）<input
            type="number"
            step="0.01"
            required
            min="0.01"
            max="9999.99"
            v-model="draft.price"
            placeholder="0.00"
        /></label>
        <label
          >有效期至<input
            type="date"
            required
            :min="h.today"
            max="9999-12-31"
            v-model="draft.expirationDate"
            aria-label="有效期至"
        /></label>
        <label
          >初始库存<input
            type="number"
            min="0"
            max="1000000"
            required
            v-model.number="draft.quantity"
            aria-label="初始库存"
        /></label>
        <label
          >预警值<input
            type="number"
            min="0"
            max="1000000"
            required
            v-model.number="draft.thresholdQty"
            aria-label="预警值"
        /></label>
      </div>
      <label
        >首批批号<input
          v-model.trim="draft.batchCode"
          maxlength="32"
          pattern="[A-Za-z0-9][A-Za-z0-9._\-]{0,31}"
          placeholder="选填，默认 INITIAL"
      /></label>
      <label>生产厂家<input v-model.trim="draft.manufacturer" maxlength="96" placeholder="按最小销售包装填写厂家全称" /></label>
      <p class="muted">同一药品可分批入库。初始库存大于零时，将记录一笔建档入库。</p>
      <button class="primary" :disabled="h.busy">保存药品档案</button>
    </form>
    <form v-else-if="mode && current" class="form" @submit.prevent="save">
      <div class="stock-snapshot">
        <b>{{ current.name }} · {{ current.spec }}</b>
        <small v-if="current.manufacturer">{{ current.manufacturer }}</small>
        <span
          >实存 {{ current.quantity }} {{ current.unit }}　已预留 {{ current.reservedQty }}
          {{ current.unit }}</span
        >
      </div>
      <template v-if="mode === 'limit'">
        <label
          >预警值（{{ current.unit }}）<input
            type="number"
            min="0"
            max="1000000"
            required
            v-model.number="draft.thresholdQty"
            aria-label="新预警值"
        /></label>
        <p class="muted">可用库存小于或等于该值时，药品将列入低库存清单。</p>
        <button class="primary" :disabled="h.busy || draft.thresholdQty === current.thresholdQty">
          保存预警值
        </button>
      </template>
      <p v-else-if="loading" role="status">正在查询批次…</p>
      <p v-else-if="error" role="alert">
        {{ error }} <button type="button" class="link" @click="loadLots(current.id)">重新加载</button>
      </p>
      <template v-else-if="mode === 'lots'">
        <p class="muted">
          按有效期从近到远发药。过期库存 {{ current.expiredQty }} {{ current.unit }}，不参与发药。
        </p>
        <ul class="drug-lots">
          <li v-for="b in batches" :key="b.id">
            <span
              ><b>{{ b.code }}</b
              ><small :class="{ warn: b.expiresOn < addDay(h.today, 31) }"
                >{{ b.expiresOn < h.today ? '已过期' : '有效期至' }} {{ b.expiresOn }}</small
              ></span
            ><strong>{{ b.quantity }} {{ current.unit }}</strong>
          </li>
        </ul>
        <button type="button" @click="close" class="secondary">关闭明细</button>
      </template>
      <template v-else>
        <label
          >{{ mode === 'in' ? '入库数量' : '出库数量' }}
          <input type="number" v-model.number="amount" min="1" max="10000" required aria-label="变动数量" />
        </label>
        <label
          >库存批次<select v-model="lot" aria-label="库存批次">
            <option value="" :disabled="adding">
              {{ adding ? '请选择入库批次' : '按效期自动出库（跳过过期批次）' }}
            </option>
            <option
              v-for="b in batches"
              :key="b.id"
              :value="b.code"
              :disabled="adding ? b.expiresOn < h.today : !b.quantity"
            >
              {{ b.code }} · {{ b.expiresOn }} · {{ b.quantity }}{{ current.unit
              }}{{ b.expiresOn < h.today ? '（已过期）' : '' }}
            </option>
            <option v-if="adding" value="+">＋ 新增批次</option>
          </select></label
        >
        <template v-if="adding && lot === '+'">
          <label
            >新批号<input
              v-model.trim="draft.batchCode"
              maxlength="32"
              placeholder="请输入药品包装上的批号"
              required
          /></label>
          <label
            >有效期至<input
              v-model="draft.expirationDate"
              :min="h.today"
              max="9999-12-31"
              type="date"
              required
          /></label>
        </template>
        <p v-if="!adding && activeLot && activeLot.expiresOn < h.today" class="warn">
          已过期批次，仅用于报损或盘点核销，请填写原因。
        </p>
        <label
          >调整原因<input maxlength="72" required v-model.trim="reason" placeholder="填写本次变动原因"
        /></label>
        <p v-if="issue" class="warn" role="alert">{{ issue }}</p>
        <p v-else class="muted">
          调整后实存 <b>{{ after }} {{ current.unit }}</b>
        </p>
        <button class="primary" :disabled="h.busy || !!issue || !reason">
          {{ mode === 'in' ? '确认入库' : '确认出库' }}
        </button>
      </template>
    </form>
  </EditorDialog>
</template>
<style scoped>
.drug-maker { white-space: normal; overflow-wrap: anywhere; }
.staff-toolbar-stock .finder { flex: 1 1 260px; min-width: 0; }
@media (max-width: 768px) {
  .staff-toolbar-stock .finder { flex-basis: 100%; }
}
.stock-menu {
  padding: 16px 22px 0;
  max-width: 100%;
}
.stock-menu .switchbar {
  max-width: 100%;
  overflow-x: auto;
  scrollbar-width: thin;
}
.stock-menu button {
  font-size: 13px;
  padding: 0 14px;
  min-height: 34px;
  flex: none;
}
.stock-menu .compact {
  display: none;
}
.stock-menu ~ :deep(.scroll td small) {
  display: block;
  margin: 2px 0 0;
  overflow-wrap: anywhere;
  white-space: normal;
}
.stock-menu button:focus-visible {
  outline: 2px solid var(--teal);
  outline-offset: -2px;
}
@media (max-width: 768px) {
  .stock-menu {
    padding: 12px 14px 0;
  }
  .stock-menu .switchbar {
    display: grid;
    grid-template-columns: repeat(5, minmax(0, 1fr));
  }
  .stock-menu button {
    white-space: normal;
    padding: 4px;
    min-height: 44px;
    font-size: 12px;
    line-height: 1.3;
    flex-direction: column;
  }
  .stock-menu button {
    gap: 3px;
  }
}
@media (max-width: 440px) {
  .stock-menu button span {
    display: none;
  }
  .stock-menu button .compact {
    display: inline;
  }
}

.form input[type='date'] {
  background: var(--night-surface, #fff);
  min-width: 0;
  width: 100%;
  min-height: 40px;
  border: 1px solid var(--night-edge, #d5e0e8);
  border-radius: 8px;
  padding: 8px 10px;
  color: var(--ink);
  font: inherit;
}
.form input[type='date']:focus {
  outline: 2px solid var(--night-edge, #b6e2dc);
  border-color: var(--teal);
}
@media (max-width: 640px) {
  .form button,
  .form input,
  .form select {
    min-height: 44px;
  }
}

.drug-lots {
  list-style: none;
  padding: 0;
  margin: 0;
  max-height: 45vh;
  overflow: auto;
}
.drug-lots li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: center;
  border-bottom: 1px solid var(--line);
  padding: 10px 0;
}
.drug-lots span {
  overflow-wrap: anywhere;
  min-width: 0;
}
.drug-lots strong {
  white-space: nowrap;
}
.drug-lots small {
  display: block;
  margin-top: 4px;
}
.form select {
  min-width: 0;
  max-width: 100%;
  text-overflow: ellipsis;
}

.stock-metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 20px 22px 0;
  gap: 12px;
}
.stock-metrics button {
  justify-content: flex-start;
  text-align: left;
  gap: 13px;
  padding: 14px 16px;
  border-radius: 11px;
  background: var(--night-well, #f7f9fb);
  border: 1px solid transparent;
}
.stock-metrics button:hover {
  background: var(--night-tint-blue, #eff5f7);
}
.stock-metrics button.selected {
  background: var(--night-well, #f0faf7);
  border-color: var(--night-edge, #8ccfc1);
}
.stock-metrics span {
  font-size: 12.5px;
  line-height: 1.4;
  color: var(--mid);
}
.stock-metrics b {
  font-size: 23px;
  font-weight: 630;
  display: block;
  line-height: 1.15;
  color: var(--ink);
  margin-top: 5px;
  font-variant-numeric: tabular-nums;
}
.stock-metrics small {
  font-size: 12px;
  color: var(--mid);
  font-weight: 420;
}
.stock-metrics i {
  display: grid;
  width: 36px;
  height: 36px;
  flex-shrink: 0;
  place-items: center;
  border-radius: 11px;
  color: var(--teal);
  background: var(--night-tint-mint, #d9f2ea);
}
.metric-low i {
  background: var(--night-tint-amber, #ffede3);
  color: var(--night-copy-red, #bb5328);
}
.metric-expiry i {
  background: var(--night-tint-amber, #fff0d8);
  color: var(--night-copy-amber, #a36610);
}
.metric-reserved i {
  background: var(--night-tint-blue, #e3edff);
  color: var(--night-copy-blue, #416eb6);
}
.inventory .wrap {
  max-width: 180px;
  overflow-wrap: anywhere;
}
.limit {
  border-bottom: 1px dashed var(--night-edge, #90b3af);
  color: var(--teal-dark);
  font-weight: 550;
  min-height: 29px;
}
.inventory .warn,
.warn {
  color: var(--orange);
}
.note {
  margin-right: auto;
  white-space: normal;
}
.stock-snapshot {
  background: var(--night-well, #f0f8f6);
  border-radius: 10px;
  padding: 13px 15px;
  display: grid;
  gap: 5px;
  overflow-wrap: anywhere;
}
.stock-snapshot span {
  color: var(--mid);
  font-size: 13px;
}
.split {
  display: grid;
  gap: 15px;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.split input {
  width: 100%;
  min-width: 0;
}
@media (max-width: 1120px) {
  .stock-metrics button {
    padding: 12px;
    gap: 9px;
  }
  .stock-metrics {
    gap: 8px;
  }
  .stock-metrics i {
    width: 31px;
    height: 31px;
  }
}
@media (max-width: 950px) {
  .stock-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 580px) {
  .stock-metrics {
    padding: 12px 12px 0;
  }
  .stock-metrics button {
    padding: 12px 9px;
  }
  .stock-metrics b {
    font-size: 19px;
  }
  .note {
    flex-basis: 100%;
  }
  .pager {
    flex-wrap: wrap;
  }
  .split {
    gap: 11px 9px;
  }
}
@media (max-width: 520px) {
  .split {
    grid-template-columns: 1fr;
  }
}
</style>

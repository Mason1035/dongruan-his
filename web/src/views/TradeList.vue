<script setup lang="ts">
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import { useHis } from '../store'
import { api } from '../api'
import { channels, states, stamp, type Trade } from '../payments'
import { vid, money, time } from '../utils'
const h = useHis()
const items = ref<Trade[]>([]),
  page = ref(1),
  more = ref(false),
  loading = ref(false),
  error = ref('')
const chosen = ref<string>('')
const timeBasis = ref<'ISSUED' | 'SETTLED'>('ISSUED')
watch(timeBasis, (basis) => {
  if (basis === 'SETTLED' && !['', 'SUCCESS', 'REFUND'].includes(state.value)) state.value = ''
})
const term = ref(''),
  channel = ref(''),
  state = ref('')
let seq = 0,
  timer = 0,
  searchTimer = 0
async function load() {
  clearTimeout(searchTimer)
  const n = ++seq
  loading.value = true
  try {
    const params = new URLSearchParams({
      day: h.day,
      timeBasis: timeBasis.value,
      page: String(page.value),
      term: term.value.trim(),
      channel: channel.value,
      state: state.value,
    })
    const res = await api<{ rows: Trade[]; hasNext: boolean }>('/payments?' + params)
    if (seq !== n) return
    items.value = res.rows
    more.value = res.hasNext
    error.value = ''
  } catch (e) {
    if (n === seq) error.value = e instanceof Error ? e.message : '查询失败'
  } finally {
    if (n === seq) loading.value = false
  }
}
function refOf(t: Trade) {
  return t.tradeNo || [t.registerId, t.orderId, t.createdAt, t.amount, t.method].join('-')
}
function show(t: Trade) {
  chosen.value = refOf(t) === chosen.value ? '' : refOf(t)
}
function flip(n: number) {
  page.value += n
  chosen.value = ''
  items.value = []
  load()
}
watch(
  [() => h.day, term, channel, state, timeBasis],
  ([, text], prev) => {
    seq++
    page.value = 1
    chosen.value = ''
    more.value = false
    error.value = ''
    items.value = []
    clearTimeout(searchTimer)
    if (text && text !== prev?.[1]) {
      loading.value = true
      searchTimer = window.setTimeout(load, 250)
    } else load()
  },
  { immediate: true },
)
onMounted(
  () =>
    (timer = window.setInterval(() => {
      if (!document.hidden && !loading.value) load()
    }, 8000)),
)
onBeforeUnmount(() => {
  seq++
  clearInterval(timer)
  clearTimeout(searchTimer)
})
</script>
<template>
  <div class="toolbar staff-toolbar-trades">
    <label class="finder"
      ><I name="Search" /><input
        v-model="term"
        type="search"
        maxlength="80"
        aria-label="检索支付记录"
        placeholder="单号、合并单号、渠道流水或项目"
    /></label>
    <select v-model="timeBasis" aria-label="查询日期口径">
      <option value="ISSUED">按建单日</option>
      <option value="SETTLED">按收退款发生日</option>
    </select>
    <select v-model="channel" aria-label="按支付渠道筛选">
      <option value="">全部渠道</option>
      <option v-for="(label, k) in channels" :key="k" :value="k">{{ label }}</option>
    </select>
    <select v-model="state" aria-label="按交易结果筛选">
      <option value="">全部结果</option>
      <template v-for="(label, k) of states" :key="k">
        <option v-if="timeBasis === 'ISSUED' || k === 'SUCCESS'" :value="k">{{ label }}</option>
      </template>
      <option value="REFUND">已退款</option>
    </select>
    <button class="secondary last" :disabled="loading" @click="load">
      <I name="RefreshCw" :size="15" />刷新
    </button>
  </div>
  <p class="trade-hint muted" role="status">
    {{
      timeBasis === 'ISSUED'
        ? '按建单时间查所有支付尝试。跨日对账请切至“按收退款发生日”。'
        : '按实际收退款时间查已入账明细，与收支流水和日结一致。'
    }}
    合并付款按项目分行。
  </p>
  <p v-if="error" class="warning">{{ error }}</p>
  <div class="scroll" tabindex="0" role="region" aria-label="支付记录列表">
    <table class="staff-table staff-tradelist">
      <thead>
        <tr>
          <th>{{ timeBasis === 'ISSUED' ? '创建时间' : '收退款时间' }}</th>
          <th>商户单号尾号</th>
          <th>交易内容</th>
          <th>模拟渠道</th>
          <th>金额</th>
          <th>结果</th>
          <th class="end">查看</th>
        </tr>
      </thead>
      <tbody>
        <template v-for="t in items" :key="refOf(t)">
          <tr class="hot staff-card trade-row" @click="show(t)">
            <td :data-label="timeBasis === 'ISSUED' ? '创建时间' : '收退款时间'">
              {{ time(timeBasis === 'ISSUED' ? t.issuedAt : t.createdAt) }}
            </td>
            <td class="ticket cell-head">{{ t.tradeNo ? '尾号 ' + t.tradeNo.slice(-8) : '历史流水' }}</td>
            <td class="cell-full" data-label="交易内容">
              <b>{{ t.label }}</b
              ><small>{{ t.registerId ? vid(t.registerId) : '未生成挂号单' }}</small>
              <small v-if="t.bundleNo">合并单 {{ t.bundleNo.slice(-8) }}</small>
            </td>
            <td data-label="模拟渠道">{{ channels[t.payChannel] }}</td>
            <td class="cell-amount" data-label="金额">
              <b :class="{ danger: t.amount < 0 }">{{ money(t.amount) }}</b>
            </td>
            <td class="cell-status">
              <span
                class="tag"
                :class="
                  t.amount < 0
                    ? 'REFUNDED'
                    : t.payState === 'SUCCESS'
                      ? 'DONE'
                      : t.payState === 'PENDING'
                        ? 'UNPAID'
                        : 'VOID'
                "
                >{{ t.amount < 0 ? '已退款' : states[t.payState] }}</span
              >
            </td>
            <td class="end cell-actions">
              <div class="actions">
                <button class="link" @click.stop="show(t)" :aria-expanded="chosen === refOf(t)">
                  {{ chosen === refOf(t) ? '收起' : '详情' }}
                </button>
              </div>
            </td>
          </tr>
          <tr v-if="chosen === refOf(t)" class="trade-detail-row">
            <td colspan="7">
              <div class="trade-info">
                <p>商户单号　{{ t.tradeNo || '历史流水' }}</p>
                <p v-if="t.bundleNo">合并付款单　{{ t.bundleNo }}</p>
                <p>创建时间　{{ stamp(t.issuedAt) }}</p>
                <p>渠道流水　{{ t.gatewayNo || '尚无回执' }}</p>
                <p v-if="t.originalNo">原收款单　{{ t.originalNo }}</p>
                <p>
                  经办人　{{ t.actor }}　·　{{
                    t.payState === 'PENDING'
                      ? '失效时间 ' + stamp(t.expiresAt)
                      : '处理时间 ' + stamp(t.createdAt)
                  }}
                </p>
                <p v-if="t.reason">{{ t.reason }}</p>
                <button v-if="t.registerId" class="link" @click="h.view(t.registerId, 'fees')">
                  查看本次就诊费用 <I name="ArrowRight" :size="14" />
                </button>
              </div>
            </td>
          </tr>
        </template>
      </tbody>
    </table>
  </div>
  <div v-if="!items.length && !error" class="empty">
    {{
      loading
        ? '正在查询…'
        : term || state || channel
          ? '没有匹配的支付记录'
          : '当日暂无模拟支付单。预置业务可在收支流水查看。'
    }}
  </div>
  <div class="pager" v-if="items.length || page > 1">
    <button class="icon-btn" :disabled="loading || page === 1" aria-label="上一页" @click="flip(-1)">
      <I name="ChevronLeft" />
    </button>
    第 {{ page }} 页
    <button class="icon-btn" :disabled="loading || !more" aria-label="下一页" @click="flip(1)">
      <I name="ChevronRight" />
    </button>
  </div>
</template>
<style scoped>
.trade-hint {
  font-size: 13px;
  line-height: 1.65;
  margin: 0 2px 12px;
}
.trade-info p {
  overflow-wrap: anywhere;
}
.trade-info {
  background: var(--night-well, #f4f9f9);
  border-radius: 10px;
  padding: 14px 18px;
  display: grid;
  gap: 6px;
  font-size: 13px;
  justify-items: start;
  color: var(--text);
}
</style>

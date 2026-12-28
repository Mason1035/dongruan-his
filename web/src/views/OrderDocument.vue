<script setup lang="ts">
import { rxDecision } from './rx/stages'
import type { Paper, PaperRow } from '../paper'
import SavePdf from './SavePdf.vue' 
import { computed, nextTick, ref } from 'vue'
import type { Item, Visit, Doctor } from '../types'
import { hasPublishedReport } from '../clinical'
import { kinds, status, problem, vid } from '../utils'
const props = defineProps<{ order: Item; visit: Visit; doctor?: Doctor }>()
const doc = computed(() => props.order.document)
const usage = computed(() => doc.value?.usage)
function resultPaper():Paper {
  const {order:o,visit:v,doctor:d}=props, rx=o.kind==='RX', u=usage.value, record=doc.value
  const rows:PaperRow[]=[
    ['就诊人',v.realName+'    '+v.visitDay],['门诊',[d?.department,d?.name].filter(Boolean).join('    ')],
    ['项目',o.itemName+(rx?' × '+o.quantity:'')],['当前状态',status(o)],
    ['更新时间',o.updatedAt.replace('T',' ').slice(0,19)]
  ]
  if(o.instruction)rows.push(['备注',o.instruction])
  if(rxDecision(o)) rows.push(['处方处理记录',rxDecision(o)])
  if(record?.decision) rows.push([record.decision==='REJECTED'?'药房驳回并退款':'退药并退款',record.reason||'已退款'])
  if(o.report)rows.push(['报告内容',o.report])
  if(o.progress?.sampleType) rows.push(['样本类型',o.progress.sampleType])
  for(const r of record?.readings||[]) {
    rows.push([r.name,r.value+' '+r.unit+'    '+(r.flag==='HIGH'?'偏高':r.flag==='LOW'?'偏低':'范围内')+'    参考 '+r.low+' – '+r.high])
  }
  if(record?.readings?.length) rows.push(['说明','仅对比本次录入的模拟参考范围。'])
  if(u)rows.push(['用法',u.route],['单次用量',u.dose],['频次',u.frequency],['天数',u.days+' 天'])
  if(record?.author)rows.push(['记录人',record.author])
  const reviewer=o.progress?.reviewer||record?.reviewedBy
  if(reviewer)rows.push([o.kind==='TREAT'?'处置确认人':'复核人',reviewer])
  return {title:rx?'门诊处方记录':kinds[o.kind]+'报告',subtitle:vid(v.id)+'    /    项目号  '+o.id,rows}
}
const printing = ref(false)
async function printOne() {
  if (printing.value) return
  printing.value = true
  try {
    await nextTick()
    window.print()
  } catch {
    problem(new Error('当前环境不支持打印，请在系统浏览器打开后重试。'))
  } finally {
    printing.value = false
  }
}
</script>
<template>
  <template v-if="hasPublishedReport(order) || order.kind === 'RX'">
    <Teleport to="body" :disabled="!printing">
      <div class="result-sheet" :class="{ 'single-report-print': printing }">
        <header v-if="printing">
          <strong>东软云医疗 · {{ kinds[order.kind] }}{{ order.kind === 'RX' ? '记录' : '报告' }}</strong>
          <p>{{ visit.realName }}　{{ visit.visitDay }}　{{ doctor?.department }}　{{ doctor?.name }}</p>
          <h2>
            {{ order.itemName }}<span v-if="order.kind === 'RX'"> × {{ order.quantity }}</span>
          </h2>
          <p>
            {{ status(order) }}　项目 #{{ order.id }}　{{ order.updatedAt.replace('T', ' ').slice(0, 16) }}
          </p>
          <p v-if="order.instruction">备注　{{ order.instruction }}</p>
        </header>
        <p v-if="doc?.decision" class="decision">
          <b>{{ doc.decision === 'REJECTED' ? '药房已驳回并退款' : '已退药并退款' }}</b
          ><br />{{ doc.reason }}
        </p>
        <p v-if="rxDecision(order)" class="observation">{{ rxDecision(order) }}</p>
        <p v-if="order.report" class="observation">{{ order.report }}</p>
        <div v-if="doc?.readings?.length" aria-label="检验指标" class="measurements">
          <div v-for="r in doc.readings" :key="r.name" class="result-grid">
            <b>{{ r.name }}</b
            ><span :class="r.flag">{{
              r.flag === 'HIGH' ? '↑ 偏高' : r.flag === 'LOW' ? '↓ 偏低' : '范围内'
            }}</span>
            <strong>{{ r.value }} {{ r.unit }}</strong
            ><span>参考 {{ r.low }} – {{ r.high }}</span>
          </div>
          <small>标记仅比较本次录入的模拟参考范围。请回原诊室查看结果。</small>
        </div>
        <dl v-if="usage" class="dosage">
          <dt>用法</dt>
          <dd>{{ usage.route }}</dd>
          <dt>单次用量</dt>
          <dd>{{ usage.dose }}</dd>
          <dt>频次</dt>
          <dd>{{ usage.frequency }}</dd>
          <dt>天数</dt>
          <dd>{{ usage.days }} 天</dd>
        </dl>
        <footer v-if="printing">教学模拟 · 无临床及取药效力</footer>
      </div>
    </Teleport>
    <SavePdf :label="order.kind === 'RX' ? '处方' : '报告'" :paper="resultPaper" />
    <button class="link print-one" type="button" :disabled="printing" @click="printOne">
      <I name="Printer" :size="16" />{{ order.kind === 'RX' ? '打印处方' : '打印报告' }}
    </button>
  </template>
</template>
<style scoped>
.result-sheet {
  overflow-wrap: anywhere;
  font-size: 1rem;
  line-height: 1.6;
}
.observation,
.decision {
  margin: 10px 0 4px;
  padding: 12px 14px;
  background: var(--night-well, #eff8f6);
  border-radius: 12px;
  white-space: pre-line;
}
.decision {
  color: var(--night-copy-amber, #82370c);
  background: var(--night-well, #fff4e7);
}
.result-grid,
.dosage {
  display: grid;
  gap: 2px 10px;
  align-items: baseline;
  margin: 0;
  padding: 12px 0;
  border-bottom: 1px solid var(--line);
  break-inside: avoid;
}
.result-grid {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.08fr);
  font-variant-numeric: tabular-nums;
}
.result-grid span {
  text-align: right;
  color: var(--night-copy, #526773);
  font-size: 0.93em;
}
.result-grid .HIGH,
.result-grid .LOW {
  font-weight: 700;
  color: var(--night-copy-red, #a04018);
}
.measurements small {
  display: block;
  line-height: 1.6;
  margin-top: 8px;
}
.dosage {
  grid-template-columns: 5em minmax(0, 1fr);
}
.dosage dt {
  color: var(--night-copy, #526773);
}
.dosage dd {
  margin: 0;
}
.print-one {
  min-height: 44px;
}
:global(.care-large) .result-sheet {
  font-size: 1.15rem;
}
@media print {
  :global(body:has(> .single-report-print) > :not(.single-report-print)) {
    display: none !important;
  }
  .single-report-print {
    display: block !important;
    width: 100%;
    font-size: 12pt;
    color: black;
  }
  header {
    border-bottom: 2px solid #253d44;
  }
  header strong {
    font-size: 16pt;
  }
  header p {
    margin: 6pt 0;
  }
  footer {
    margin-top: 14pt;
    border-top: 1px solid #253d44;
    padding-top: 8pt;
  }
}
</style>

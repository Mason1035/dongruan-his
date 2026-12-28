<script setup lang="ts">
import { ref } from 'vue'
import { displayDate, type Task, type WorkflowCommand } from '../clinical'
import type { Reading } from '../types'
import LabReadings from './LabReadings.vue'
import SpecimenBarcode from './SpecimenBarcode.vue'

defineProps<{ task: Task }>()
const emit = defineEmits<{ submit: [command: WorkflowCommand] }>()
const sampleType = ref('')
const barcode = ref('')
const rows = ref<Reading[]>([{ name: '', unit: '', value: '', low: '', high: '' }])
const text = ref('')
const intake = ref(false), reject = ref('')
</script>
<template>
  <form v-if="task.stage === 'READY'" class="form" @submit.prevent="emit('submit', { action: 'barcode', sampleType })">
    <label>标本类型
      <select v-model="sampleType" required>
        <option value="" disabled>请选择模拟标本</option>
        <option v-for="sample of ['模拟全血', '模拟尿液', '模拟拭子', '其他模拟标本']" :key="sample">{{ sample }}</option>
      </select>
    </label>
    <button class="primary" :disabled="!sampleType">生成标本条码</button>
  </form>
  <template v-else>
    <div class="infobar">
      <b>{{ task.sampleType }}</b> · {{ task.startedBy }}<br />
      制码时间　{{ displayDate(task.startedAt) }}
    </div>
    <SpecimenBarcode v-if="task.barcode" :value="task.barcode" :sample-type="task.sampleType" :order-id="task.orderId" />
    <form
      v-if="task.stage === 'BARCODED' || task.stage==='RECOLLECT'" class="form"
      @submit.prevent="emit('submit', { action: 'collect', barcode })"
    >
      <p v-if="task.stage==='RECOLLECT'" class="warning">上次拒收 · {{task.returnReason}}。请使用新条码登记。</p>
      <label>核对标本条码
        <input v-model.trim="barcode" inputmode="numeric" maxlength="20" required autocomplete="off"
          placeholder="扫码或输入完整条码，保留前导零" />
      </label>
      <p v-if="barcode && !task.barcode?.startsWith(barcode)" class="warning" role="alert">条码不符，请核对标本。</p>
      <p class="hint">登记后记录采样时间和工号，该项目将不能退费。</p>
      <button class="primary" :disabled="barcode !== task.barcode">确认采样登记</button>
    </form>
    <section v-if="task.stage==='COLLECTED'">
      <button type="button" class="link" @click="intake=!intake">标本签收或拒收</button>
      <div class="form" v-if="intake">
        <label>再次核对条码<input v-model.trim="barcode" inputmode="numeric" autocomplete="off" maxlength="20"/></label>
        <label>拒收原因（拒收时必填）<input v-model="reject" maxlength="200"/></label>
        <div class="buttonrow">
          <button class="secondary danger" :disabled="!reject.trim() || task.barcode!==barcode" @click="emit('submit',{action:'rejectSample',barcode,text:reject})">拒收并重新制码</button>
          <button class="primary" :disabled="task.barcode!==barcode || !!reject.trim()" @click="emit('submit',{action:'receive',barcode})">确认签收</button>
        </div>
      </div>
      <small v-else>直接发布时会同时记录签收。标本不合格时请先拒收。</small>
    </section>
    <form
      v-if="(task.stage==='COLLECTED' && !intake) || task.stage==='RECEIVED'" class="form"
      @submit.prevent="emit('submit', { action: 'labReport', text, readings: rows })"
    >
      <p>采样　{{ displayDate(task.recordedAt) }} · {{ task.recordedBy }}</p>
      <LabReadings v-model="rows" required-row />
      <label>检验结果<textarea v-model="text" maxlength="1000" rows="3" required placeholder="填写模拟检验结果" /></label>
      <button class="primary" :disabled="!text.trim() || !rows.length">发布检验报告</button>
    </form>
  </template>
</template>

<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { problem } from '../utils'
const p = defineProps<{ value: string; sampleType: string | null; orderId: number }>()
const printing = ref(false)
async function printLabel() {
  if (printing.value) return
  printing.value = true
  try {
    await nextTick()
    window.print()
  } catch {
    problem(new Error('无法打开打印窗口，请使用系统浏览器重试。'))
  } finally {
    printing.value = false
  }
}
// Numeric Interleaved 2 of 5. Each digit pair encodes five bars and five spaces.
const pattern = ['00110', '10001', '01001', '11000', '00101', '10100', '01100', '00011', '10010', '01010']
const graphic = computed(() => {
  const code = p.value
  if (!/^(?:[0-9]{2}){6,10}$/.test(code)) return
  let sequence = '0000'
  for (let i = 0; i < code.length; i += 2) {
    const bars = pattern[Number(code[i])]!, gaps = pattern[Number(code[i + 1])]!
    for (let j = 0; j < 5; j++) sequence += bars[j]! + gaps[j]!
  }
  sequence += '100'
  const bars = []
  let x = 12
  for (let k = 0; k < sequence.length; k++) {
    const width = sequence[k] === '1' ? 3 : 1
    if (k % 2 === 0) bars.push({ x, width })
    x += width
  }
  return { bars, width: x + 12 }
})
</script>
<template>
  <Teleport to="body" :disabled="!printing">
    <figure class="specimen-code" :class="{ 'specimen-label': printing }">
      <p v-if="printing">教学模拟 · {{ sampleType }} · 项目 #{{ orderId }}</p>
      <svg v-if="graphic" :viewBox="'0 0 ' + graphic.width + ' 30'" aria-hidden="true" shape-rendering="crispEdges">
        <rect width="100%" height="30" fill="white" />
        <rect v-for="bar in graphic.bars" :key="bar.x" :x="bar.x" :width="bar.width" height="30" fill="#101519" />
      </svg>
      <figcaption aria-label="标本条码">{{ value }}</figcaption>
      <button v-if="!printing" type="button" class="link" @click="printLabel">
        <I name="Printer" :size="16" />打印条码
      </button>
    </figure>
  </Teleport>
</template>
<style scoped>
.specimen-code { margin: 0 auto; background: white; width: min(320px, 100%); text-align: center; }
.specimen-code > svg { display: block; width: 100%; }
.specimen-code figcaption { margin-top: 6px; color: var(--ink); font: 600 16px/1.5 ui-monospace, monospace; letter-spacing: .12em; }
@media print {
  :global(body:has(> .specimen-label) > :not(.specimen-label)) { display: none !important; }
  .specimen-label { width: 60mm; margin: 0; color: black; break-inside: avoid; }
  .specimen-label p { font-size: 9pt; margin: 0 0 2mm; }
  .specimen-label figcaption { font-size: 11pt; margin: 1mm 0 0; color: black; }
}
</style>

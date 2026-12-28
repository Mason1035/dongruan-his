<script setup lang="ts">
import { computed } from 'vue'
import QR from '../vendor/qr/index.js'
const props = defineProps<{ url: string }>()
const vector = computed(() => {
  // Error correction level M. Leave the four-module quiet zone around every side.
  const qr = new QR(0, 0)
  qr.addData(props.url)
  qr.make()
  const n = qr.getModuleCount()
  let path = ''
  for (let r = 0; r < n; r++)
    for (let c = 0; c < n; c++) if (qr.isDark(r, c)) path += 'M' + (c + 4) + ' ' + (r + 4) + 'h1v1h-1z'
  return { box: '0 0 ' + (n + 8) + ' ' + (n + 8), path }
})
</script>
<template>
  <svg
    class="pay-qr"
    role="img"
    aria-label="打开教学模拟付款页的二维码"
    :viewBox="vector.box"
    shape-rendering="crispEdges"
  >
    <rect width="100%" height="100%" fill="white" />
    <path fill="#09262b" :d="vector.path" />
  </svg>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { images, type ImageCode } from '../clinical'

const p = defineProps<{ code: ImageCode; download?: boolean }>()
const figure = ref<SVGSVGElement>()
function save() {
  if (!figure.value) return
  const file = new Blob([new XMLSerializer().serializeToString(figure.value)], { type: 'image/svg+xml' })
  const href = URL.createObjectURL(file)
  const link = document.createElement('a')
  link.href = href
  link.download = '教学模拟影像-' + p.code + '.svg'
  document.body.append(link)
  try { link.click() } finally { link.remove() }
  setTimeout(() => URL.revokeObjectURL(href), 2000)
}
</script>
<template>
  <figure class="phantom">
    <svg
      ref="figure"
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 440 292"
      role="img"
      :aria-label="'教学模拟影像 · ' + images[code]"
    >
      <rect width="440" height="292" fill="#10212d" rx="8" />
      <g fill="#c1d4df" font-size="13" font-family="system-ui, sans-serif">
        <text x="18" y="26">教学模体　{{ images[code] }}</text>
        <text x="420" y="26" text-anchor="end">{{ code }}</text>
        <text x="220" y="273" text-anchor="middle">模拟影像 · 无患者数据 · 无诊断用途</text>
      </g>
      <g fill="none" stroke="#8ca5b5" stroke-width="1.5">
        <path d="M68 68v-24h24 M348 44h24v24 M68 218v24h24 M348 242h24v-24" />
        <path d="M68 143h21 M351 143h21 M220 44v12 M220 230v12" />
        <path v-for="n in 11" :key="n" :d="'M24 ' + (63 + 16 * (n - 1)) + (n % 5 === 1 ? 'h14' : 'h7')" />
      </g>
      <circle cx="220" cy="143" r="96" stroke="#92acba" stroke-width="2.5" fill="#2d4554" />
      <g v-if="code === 'RINGS'" fill="none">
        <circle v-for="n in 9" :key="n" cx="220" cy="143" :r="n * 9" :stroke-width="n % 3 === 0 ? 4 : 2"
                stroke="#d2e8ee" :opacity="1 - n / 18" />
        <path d="M132 143h176 M220 55v176" stroke="#c3e4e6" stroke-dasharray="3 5" />
        <circle cx="220" cy="143" r="3" fill="white" />
      </g>
      <g v-else-if="code === 'GRID'" stroke="#c9dfe3" stroke-width="1.5">
        <path v-for="n in 9" :key="n" :d="'M163 ' + (86 + (n-1) * 14.25) + 'h114 M' + (163 + (n-1) * 14.25) + ' 86v114'" />
        <circle v-for="n in 9" :key="'dot'+n" :cx="163+((n-1)%3)*57" :cy="86+Math.floor((n-1)/3)*57"
                r="4" fill="#d7e5ec" />
      </g>
      <g v-else>
        <rect v-for="n in 8" :key="n" :x="150 + (n-1) * 18" y="91" width="14" height="104"
              fill="#f1f6f5" :opacity="n / 8" />
        <path d="M148 82h144 M148 204h144" stroke="#aac3cc" />
      </g>
    </svg>
    <figcaption v-if="download">
      <button type="button" class="link" @click="save"><I name="Download" :size="16" />下载模拟影像</button>
    </figcaption>
  </figure>
</template>
<style scoped>
.phantom { padding: 0; width: min(100%, 440px); margin-inline: auto; }
.phantom > svg { display: block; width: 100%; height: auto; }
.phantom figcaption { display: flex; justify-content: flex-end; padding-top: 8px; }
.phantom button { min-height: 44px; }
</style>

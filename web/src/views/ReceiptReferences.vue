<script setup lang="ts">
import type { Receipt } from '../types'

defineProps<{ receipt: Receipt }>()
</script>

<template>
  <p v-if="receipt.tradeNo" class="gateway-ref">商户单号　{{ receipt.tradeNo }}</p>
  <p v-if="receipt.sourceActor" class="gateway-ref">原收款人　{{ receipt.sourceActor }}</p>
  <p v-if="receipt.bundleNo" class="gateway-ref">合并付款单　{{ receipt.bundleNo }}</p>
  <p v-if="receipt.gatewayNo" class="gateway-ref">渠道流水　{{ receipt.gatewayNo }}</p>
  <p v-if="receipt.originalNo" class="gateway-ref">原收款单　{{ receipt.originalNo }}</p>
</template>

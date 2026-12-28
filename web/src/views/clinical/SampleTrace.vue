<script setup lang="ts">
import {ElDialog} from 'element-plus'
import {ref} from 'vue'
import {moment,useResource} from './records'
const p=defineProps<{orderId:number}>()
const show=ref(false)
const {rows,read,loading,error}=useResource<{barcode:string;action:string;reason:string;staff:string;at:string}[]>(()=>'/clinical/specimens/'+p.orderId,[])
</script>
<template>
<button class="link" @click="show=true;read(true)">标本流转</button>
<ElDialog v-if="show" :model-value="true" append-to-body title="标本流转记录" width="500px" @close="show=false">
  <p>检验项目 #{{orderId}}</p>
  <p v-if="error" class="warning">{{error}}</p>
  <p v-else-if="!rows.length">{{loading?'载入中…':'暂无流转记录'}}</p>
  <div v-for="(r,i) in rows" :key="i" class="step">
    <b>{{r.action}}</b>　{{r.barcode}} <p v-if="r.reason">{{r.reason}}</p>
    <small>{{r.staff}} · {{moment(r.at)}}</small>
  </div>
</ElDialog>
</template>
<style scoped>.step{padding:10px 0;border-bottom:1px solid var(--line);overflow-wrap:anywhere}.step small{display:block}</style>

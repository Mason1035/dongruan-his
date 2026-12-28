<script setup lang="ts">
import { computed, ref, onMounted, onBeforeUnmount } from 'vue'
import { api } from '../api'
import { assistantBase, type AssistantDocument } from '../assistant'

type Edition = AssistantDocument & {updatedAt:string}
const p = defineProps<{id:number}>()
const left = ref<Edition>()
const right = ref<Edition>()
const docs = ref<Edition[]>()
const error = ref('')
let active = true
const fields = [
  ['标题',(d:Edition) => d.title],
  ['关键词',(d:Edition) => d.keywords],
  ['发布范围',(d:Edition) => d.published ? d.allowModel ? '已发布 · 已批准外部整理' : '已发布 · 仅本地' : '草稿 · 仅本地'],
  ['正文',(d:Edition) => d.body],
] as const
const differences = computed(() => fields.map(([name,read]) => {
  const a = Array.from(left.value ? read(left.value) : '')
  const b = Array.from(right.value ? read(right.value) : '')
  let i = 0, j = 0
  while (i < a.length && a[i] === b[i]) i++
  while (j+i < Math.min(a.length,b.length) && a[a.length-1-j] === b[b.length-1-j]) j++
  const changed = i !== a.length || i !== b.length
  return {name,changed,columns:[a,b].map(text=>({
    before:text.slice(0,i).join(''), mid:text.slice(i,text.length-j).join(''), after:text.slice(text.length-j).join(''),
  }))}
}))
onMounted(async()=>{
  try {
    const rows = await api<Edition[]>(assistantBase+'documents/'+p.id+'/history')
    if (!active) return
    docs.value = rows
    right.value = rows[0]
    left.value = rows[1] ?? rows[0]
  } catch(e){ if (active) error.value = (e as Error).message }
})
onBeforeUnmount(()=>{active=false})
</script>
<template>
  <section class="history">
    <small v-if="error" role="alert">{{error}}</small>
    <small v-else-if="!docs" role="status">正在读取历史版本…</small>
    <small v-else-if="!docs.length">尚无可比对的存档。</small>
    <template v-else>
      <small>显示升级以来最近 30 个版本。{{docs.length===1 ? '当前只有一个版本。' : '标记从第一处到最后一处变动的文字。'}}</small>
      <div class="versions">
        <label v-if="docs.length>1">对照版本
          <select v-model="left"><option v-for="d in docs" :key="d.revision" :value="d">v{{d.revision}} · {{d.updatedAt.slice(0,16).replace('T',' ')}}</option></select>
        </label>
        <label>查看版本
          <select v-model="right"><option v-for="d in docs" :key="d.revision" :value="d">v{{d.revision}} · {{d.updatedAt.slice(0,16).replace('T',' ')}}</option></select>
        </label>
      </div>
      <div v-for="row in differences" :key="row.name">
        <b>{{row.name}} <span v-if="row.changed">有变更</span></b>
        <div class="versions">
          <div v-for="(part,i) in docs.length===1?row.columns.slice(1):row.columns" :key="i" class="text">
            <small>v{{docs.length===1||i===1 ? right?.revision : left?.revision}}</small>
            {{part.before}}<mark v-if="part.mid">{{part.mid}}</mark>{{part.after}}
          </div>
        </div>
      </div>
    </template>
  </section>
</template>
<style scoped>
.history{padding:12px;display:grid;gap:12px;background:var(--faint);font-size:14px;border-radius:8px}
.versions{display:grid;gap:10px;grid-template-columns:repeat(auto-fit,minmax(min(100%,215px),1fr))}
.text{padding:8px;white-space:pre-wrap;border-left:2px solid var(--line);overflow-wrap:anywhere;min-width:0;max-height:280px;overflow:auto}
mark{color:var(--night-copy-amber,#693d00);background:var(--night-tint-amber,#ffecbf)}
.history b span{color:var(--night-copy-amber,#964307)}
</style>

<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {ElDrawer} from 'element-plus'
import {useHis} from '../../store'
import {requestKey,confirm,money} from '../../utils'
import {guardEdit} from '../../desk/workspace'
import {moment,useResource} from '../clinical/records'
import ListPager from '../ListPager.vue'

interface Row {id:number;name:string;code:string;spec:string;unit:string;manufacturer?:string;
  mnemonic?:string;priceFen:number;revision:number;lastChangedAt?:string}
interface PriceEvent {revision:number;oldFen:number;newFen:number;actor:string;reason:string;at:string}
const h=useHis(), endpoint='/admin/medicine-prices'
const {rows,read,loading,error}=useResource<Row[]>(()=>endpoint,[])
const query=ref(''), changed=ref(false),page=ref(1)
const selected=ref<Row>(),price=ref(''),reason=ref(''),asking=ref(false)
const history=useResource<PriceEvent[]>(()=>endpoint+'/'+selected.value?.id,[])
const entries=history.rows,historyError=history.error,historyBusy=history.loading
const filtered=computed(()=>{
  const keys=query.value.toLowerCase().trim().split(/\s+/).filter(Boolean)
  return rows.value.filter(row=>{
    if(changed.value&&!row.revision)return false
    const text=[row.name,row.code,row.spec,row.manufacturer,row.mnemonic].join(' ').toLowerCase()
    return keys.every(k=>text.includes(k))
  })
})
const pageSize=12
const pages=computed(()=>Math.max(1,Math.ceil(filtered.value.length/pageSize)))
const shown=computed(()=>filtered.value.slice((page.value-1)*pageSize,page.value*pageSize))
watch([query,changed],()=>{page.value=1})
watch(pages,n=>{page.value=Math.min(page.value,n)})
const amount=computed(()=>{
  const parts=/^([0-9]{1,4})(?:\.([0-9]{1,2}))?$/.exec(price.value.trim())
  if(!parts)return 0
  return Number(parts[1])*100+Number((parts[2]||'').padEnd(2,'0'))
})
const dirty=()=>!!selected.value && (!!price.value || !!reason.value)
guardEdit({scope:'pricing',label:()=>selected.value?.name+' 调价',dirty})
const locked=computed(()=>h.offline||h.busy||asking.value||h.restricted('PRICE'))
const stale=computed(()=>!!selected.value && selected.value.revision!==(entries.value[0]?.revision??0))
const ready=computed(()=>amount.value>0 && amount.value!==selected.value?.priceFen && reason.value.trim() &&
  !locked.value&&!historyBusy.value&&!historyError.value&&!stale.value)
function open(row:Row){
  selected.value=row
  price.value=''
  reason.value=''
  void history.read(true)
}
function reset(){selected.value=undefined;history.invalidate();price.value='';reason.value=''}
async function close(){
  if(asking.value||h.busy)return
  if(dirty() && !await confirm('尚未提交对 '+selected.value?.name+' 的调价。关闭后会清空本次输入。','放弃调价？','放弃'))return
  reset()
}
async function submit(){
  const row=selected.value
  if(!row||!ready.value)return
  const body={oldFen:row.priceFen,newFen:amount.value,revision:row.revision,reason:reason.value.trim(),requestKey:requestKey()}
  asking.value=true
  try{
    if(!await confirm(row.name+' · '+row.code+'\n'+row.spec+' / '+row.unit+' · '+(row.manufacturer||'厂家未登记')+
      '\n'+money(body.oldFen)+' → '+money(body.newFen)+'\n'+body.reason+'\n仅影响此后新开立的处方，已开单价保持不变。','核对药品与新单价','确认调价'))return
    if(selected.value!==row||h.offline||h.busy||h.restricted('PRICE'))return
    if(await h.act(endpoint+'/'+row.id,body,'单价已更新，已开处方仍按原价结算','PUT'))reset()
    else await history.read()
    await read()
  }finally{asking.value=false}
}
onMounted(()=>read())
</script>

<template>
<section class="panel prices">
  <div class="price-filters">
    <input aria-label="检索药品" v-model="query" type="search" placeholder="名称、简码、编码、规格或厂家"/>
    <label><input type="checkbox" v-model="changed"/> 只看调过价的药品</label>
    <button class="secondary last" :disabled="loading" @click="read()"><I name="RefreshCw" :size="16"/>刷新</button>
  </div>
  <p class="price-note">按包装单位定价，调价仅影响新开处方。已开立和已缴费的项目保留开单价。</p>
  <p v-if="error" role="alert">{{error}}</p>
  <div class="price-grid">
    <table>
      <thead><tr><th>药品 / 编码</th><th>规格</th><th>厂家</th><th class="num">现单价</th><th>最近调价</th><th>操作</th></tr></thead>
      <tbody><tr v-for="r in shown" :key="r.id">
        <td><b>{{r.name}}</b><small>{{r.code}}</small></td><td>{{r.spec}}</td><td>{{r.manufacturer||'—'}}</td>
        <td class="num">{{money(r.priceFen)}} / {{r.unit}}</td><td>{{moment(r.lastChangedAt)}}</td>
        <td><button type="button" class="link" :disabled="loading||!!error||h.offline" @click="open(r)">{{h.restricted('PRICE')?'查看记录':'调价与记录'}}</button></td>
      </tr></tbody>
    </table>
  </div>
  <p v-if="!shown.length&&!error" class="empty" role="status">{{loading?'正在读取药品目录…':'没有匹配的药品'}}</p>
  <ListPager v-model="page" :pages="pages" :total="filtered.length"/>
  <ElDrawer v-if="selected" :model-value="true" title="药品单价与变更记录" size="min(450px, 100%)"
    :before-close="close" append-to-body :close-on-click-modal="false">
    <div class="price-detail">
      <h3>{{selected.name}}</h3>
      <p>{{selected.code}} · {{selected.spec}} / {{selected.unit}}<br>{{selected.manufacturer||'厂家未登记'}}</p>
      <p>当前单价　<b>{{money(selected.priceFen)}} / {{selected.unit}}</b></p>
      <p v-if="historyError" role="alert">{{historyError}} <button class="link" @click="history.read()">重试</button></p>
      <p v-else-if="historyBusy" role="status">正在核对调价记录…</p>
      <p v-else-if="stale" role="alert">当前单价已变化，请关闭后刷新并重新核对。</p>
      <form v-else-if="!h.restricted('PRICE')" @submit.prevent="submit">
        <label>新单价（元 / {{selected.unit}}）<input v-model.trim="price" inputmode="decimal" placeholder="最多两位小数" maxlength="7" :disabled="locked" required/></label>
        <span v-if="price&&(!amount||amount===selected.priceFen)" role="alert">{{!amount?'请填写 0.01 至 9999.99 元，最多两位小数。':'新单价与原价相同。'}}</span>
        <label>调价原因<textarea v-model="reason" :disabled="locked" maxlength="80" rows="3" required/></label>
        <button class="primary" :disabled="!ready">核对新单价</button>
      </form>
      <h3>最近 50 次调价</h3>
      <p v-if="!entries.length&&!historyBusy&&!historyError">暂无调价记录</p>
      <div v-for="log in entries" :key="log.revision" class="price-history">
        <b>{{money(log.oldFen)}} → {{money(log.newFen)}}</b><small>{{moment(log.at)}} · {{log.actor}}</small>
        {{log.reason}}
      </div>
    </div>
  </ElDrawer>
</section>
</template>

<style scoped>
.prices{padding:16px;min-width:0}
.price-filters{display:flex;flex-wrap:wrap;gap:8px 16px;align-items:center}
.price-filters input[type=search]{width:min(320px,100%)}
.price-filters label{display:inline-flex;align-items:center;gap:6px}
.price-filters input[type=checkbox]{width:16px;height:16px}
.price-note{margin:12px 0;color:#475569;line-height:1.5}
.price-grid{overflow:auto;max-height:calc(100dvh - 338px);min-height:180px}
.price-grid table{min-width:820px;width:100%;text-align:left;font-size:14px}
.price-grid th{position:sticky;top:0;background:#f5f7fa;z-index:1}
.price-grid td{max-width:245px;overflow-wrap:anywhere}
.price-grid .num{text-align:right;white-space:nowrap;font-variant-numeric:tabular-nums}
.price-grid td:last-child,.price-grid th:last-child{position:sticky;right:0;background:white}
.price-grid th:last-child{z-index:2;background:#f5f7fa}
.prices small,.price-detail small{display:block;color:#64748b;margin-top:4px}
.price-detail{line-height:1.65;overflow-wrap:anywhere;padding:4px}
.price-detail label,.price-detail form{display:grid;gap:8px}
.price-detail form,.price-history{padding:12px 0;border-block-start:1px solid #e2e8f0}
.price-detail [role=alert],.prices [role=alert]{color:#b91c1c}
.price-history small{margin:0 0 4px}
</style>

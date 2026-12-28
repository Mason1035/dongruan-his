import { computed, ref, watch, type Ref } from 'vue'
import { remember, swap } from './workspace'
import './grid.css'

type Key = number
type Value = number|string|null|undefined
type Field<Row> = {label:string;value:(row:Row)=>Value;optional?:boolean}
export interface GridControls {
  name:string
  columns:Array<{key:string;label:string}>
  selected:Set<number>
  sort:string
  descending:boolean
  collapsed:string[]
  only:boolean
  fixed:boolean
  count:number
  toggle:(id:number)=>void
  togglePage:(ids:number[])=>void
  clear:()=>void
  toggleColumn:(key:string)=>void
  sortBy:(key:string)=>void
  pin:()=>void
  isolate:()=>void
  restore:()=>void
}
const zh=new Intl.Collator('zh-CN',{numeric:true,sensitivity:'base'})
// Only the column names and pin preference can survive sign-out. Selection is
// scoped to the active day, filters and data authorised by the current board.
export function useGrid<T extends {id:Key}>(
  name:string, source:Ref<T[]>, fields:Record<string,Field<T>>, scope:()=>unknown[],
){
  const sort=ref(''), descending=ref(false), only=ref(false), fixed=ref(true)
  const columns=Object.entries(fields).filter(([,x])=>x.optional).map(([key,x])=>({key,label:x.label}))
  const collapsed=ref<string[]>([]), selected=ref(new Set<Key>())
  const key='dr-grid-'+name
  try {
    const pref=JSON.parse(localStorage.getItem(key)||'{}')
    if(pref.fixed===false) fixed.value=false
    if(Array.isArray(pref.hidden)) collapsed.value=columns.filter(c=>pref.hidden.includes(c.key)).map(c=>c.key)
  } catch { /* Ignore invalid preferences. */ }
  const persist=()=>remember(key,{fixed:fixed.value,hidden:collapsed.value})
  const picked=computed(()=>source.value.filter(row=>selected.value.has(row.id)))
  const rows=computed(()=>{
    const list=only.value?picked.value:source.value
    const col=fields[sort.value]
    if(!col)return list
    const dir=descending.value?-1:1
    return [...list].sort((a,b)=>{
      const l=col.value(a), r=col.value(b)
      if(l==null||r==null)return Number(l==null)-Number(r==null)
      return dir*(typeof l==='number'&&typeof r==='number'? l-r : zh.compare(String(l),String(r)))
    })
  })
  const visible=(col:string)=>!collapsed.value.includes(col)
  function sortBy(col:string){
    if(!fields[col]) {sort.value='';descending.value=false;return}
    if(sort.value===col) {
      if(descending.value) {sort.value='';descending.value=false}
      else descending.value=true
    } else {sort.value=col;descending.value=false}
  }
  function toggleColumn(col:string){
    if(!columns.some(c=>c.key===col)) return
    collapsed.value=swap(collapsed.value,col)
    if(!visible(col) && sort.value===col) sortBy('')
    persist()
  }
  function pin(){fixed.value=!fixed.value;persist()}
  function restore(){sortBy('');fixed.value=true;collapsed.value=[];persist()}
  function clear(){selected.value.clear();only.value=false}
  function toggle(id:number){
    const set=selected.value
    if (set.has(id)) set.delete(id)
    else set.add(id)
    if (!set.size) only.value=false
  }
  function togglePage(ids:Key[]){
    const remove=ids.every(id=>selected.value.has(id))
    for(const id of ids) if (remove) selected.value.delete(id);else selected.value.add(id)
    if(!selected.value.size) only.value=false
  }
  watch(scope,clear)
  watch(source,live=>{
    if(!selected.value.size)return
    const valid=new Set(live.map(r=>r.id))
    for(const id of selected.value) if(!valid.has(id))selected.value.delete(id)
    if(!selected.value.size)only.value=false
  })
  const grid=computed<GridControls>(()=>({
    name,columns,collapsed:collapsed.value,selected:selected.value,sort:sort.value,descending:descending.value,
    count:selected.value.size,only:only.value,fixed:fixed.value,toggleColumn,pin,restore,clear,togglePage,toggle,sortBy,
    isolate:()=>{only.value=!only.value}
  }))
  return {rows,grid,sort,descending,only,picked,visible}
}

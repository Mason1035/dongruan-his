import { onBeforeUnmount, onMounted, watch, nextTick } from 'vue'
import { ElMessageBox } from 'element-plus'
import { portal } from './api'

// Only opaque depth numbers are placed in same-URL history entries. Names, slots,
// patient IDs, wallet capabilities and form values never go into history.
type Layer = {back:()=>void; level:number; depth:()=>number}
const layers = new Set<Layer>()
const marker = 'drPatientLayer'
let offset = 0, returning = false, url = ''
let afterClose: (() => void) | undefined
const total = () => [...layers].reduce((sum,row)=>sum+row.depth(),0)

function reconcile(){
  if(returning || portal!=='patient') return
  if (url!==location.href) {
    afterClose = undefined
    url=location.href
    offset=Number(history.state?.[marker]) || 0
  }
  const desired=total()
  if (desired < offset) {
    returning=true
    history.go(desired-offset)
    return
  }
  while(offset<desired) {
    history.pushState({...history.state,[marker]:offset+1},'',url)
    offset++
  }
  if (afterClose) {
    const go = afterClose
    afterClose = undefined
    if (desired === 0) go()
  }
}

function popped(e:PopStateEvent){
  const depth=Number(e.state?.[marker]) || 0
  if (url!==location.href) {
    afterClose = undefined
    offset=depth
    url=location.href
    returning=false
    return
  }
  if (!returning && !offset && !depth) return
  e.stopImmediatePropagation()
  const previous=offset
  offset=depth
  if (!returning && depth<previous) {
    const visible=[...layers].filter(layer=>layer.depth()>0).sort((a,b)=>b.level-a.level)
    if (document.querySelector('.el-message-box')) ElMessageBox.close()
    else visible[0]?.back()
  }
  returning=false
  void nextTick(reconcile)
}

// Close the same-URL modal entry first. Pushing the target while history.go is
// still pending can immediately take a phone user back to the previous page.
export function leavePatientDrawer(close: () => void, go: () => void) {
  if (portal !== 'patient') { close(); go(); return }
  afterClose = go
  close()
  void nextTick(reconcile)
}
if(portal==='patient') {
  window.addEventListener('popstate',popped,true)
  window.addEventListener('hashchange',()=>void nextTick(reconcile))
}

/** One hook per modal. Nested modals have higher priority than their parent. */
export function usePatientBack(level:number,back:()=>void,depth:()=>number=()=>1) {
  if(portal!=='patient') return
  const layer={level,back,depth}
  onMounted(()=>{layers.add(layer);void nextTick(reconcile)})
  watch(depth,()=>void nextTick(reconcile))
  onBeforeUnmount(()=>{layers.delete(layer);void nextTick(reconcile)})
}

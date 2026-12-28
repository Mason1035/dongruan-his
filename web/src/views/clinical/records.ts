import { onBeforeUnmount, ref, shallowRef } from 'vue'
import { token, apiFor, ApiFailure } from '../../api'
import { useHis } from '../../store'

export interface Amendment {
  id:number; visitId:number; orderId:number; kind:string; sourceRevision:number; version:number
  original:string; reason:string; addition:string; submitter:string; submittedAt:string
  state:'PENDING'|'APPROVED'|'REJECTED'; reviewer?:string; reviewedAt?:string; response?:string
}
export interface Plan {
  visitId:number; patientId:number; doctorId:number; visitDay:string; doctor:string; department:string
  dueDate:string; plan:string; revision:number; reply:string|null; replyAt:string|null
  replyFrom:string|null; response:string|null; responseAt:string|null
}
export interface Device {
  code:string;name:string;room:string;minutes:number;openHour:number;closeHour:number
  enabled:boolean;revision:number;briefing:string;serviceId:number
}
export interface Availability {devices:Device[];busy:{code:string;start:string;end:string}[]}
export interface Alert {
  orderId:number;visitId:number;patientId:number;patient:string;doctorId:number;item:string;message:string;
  issuedBy:string;issuedAt:string;receivedBy:string|null;receivedAt:string|null;handling:string|null;closedAt:string|null
}
export const auditLabel={PENDING:'待审核',APPROVED:'已发布',REJECTED:'已退回'}
export const moment=(s?:string|null)=>s?.slice(0,16).replace('T',' ')||'—'

// Ignore obsolete responses after closing a chart, changing card or refreshing a form.
export function useResource<T>(url:()=>string, initial:T) {
  const h=useHis(), rows=shallowRef<T>(initial), loading=ref(false), error=ref('')
  let epoch=0
  function invalidate(){epoch++;rows.value=initial;loading.value=false;error.value=''}
  onBeforeUnmount(invalidate)
  async function read(reset=false) {
    const value=++epoch, session=token(), path=url(), patient=h.data?.actor.patientId
    if(reset)rows.value=initial
    loading.value=true
    error.value=''
    try {
      const data=await apiFor<T>(session,path)
      if(value===epoch && session===token() && patient===h.data?.actor.patientId && path===url())rows.value=data
    }catch(e){
      if(value!==epoch)return
      if(e instanceof ApiFailure && [401,403,404].includes(e.status||0))rows.value=initial
      error.value=(e as Error).message
    }finally{if(value===epoch)loading.value=false}
  }
  return {rows,loading,error,read,invalidate}
}

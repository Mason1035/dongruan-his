import { expect } from '@playwright/test'
import { apiOk, loginViaUI, makeRequestKey, registerSamplePatient } from './helpers.mjs'

export async function checkedInPatient(patient,prefix){
  const name=prefix+String(Date.now()).slice(-5)
  await patient.setViewportSize({width:390,height:844})
  const owner=await registerSamplePatient(patient,{name,password:'His4-Verify-'+makeRequestKey('triage').slice(-10)})
  const data=await apiOk(patient,'patient','/board')
  const busy=new Set((await apiOk(patient,'','/screen')).filter(q=>q.visitState==='CALLED').map(q=>q.room))
  const dr=data.doctors.find(d=>!busy.has(d.room)&&!d.temporaryClosure&&d.remaining>1)
  expect(dr).toBeTruthy()
  const call=(page,route,body,method='POST')=>apiOk(page,page===patient?'patient':'workbench',route,{body,method})
  async function staff(account){
    const p=await patient.context().newPage()
    await p.setViewportSize({width:1366,height:768})
    await loginViaUI(p,'/workbench',account,'Demo-2026-'+account)
    return p
  }
  async function pay(subject){
    const created=await call(patient,'/payments',{channel:'WECHAT',requestKey:makeRequestKey('verify4'),...subject})
    const {trade}=await call(patient,'/payments/'+created.trade.tradeNo+'/simulate',{result:'SUCCESS'})
    expect(trade.payState).toBe('SUCCESS')
    return trade
  }
  const reg=await pay({registration:{
    doctorId:dr.id,day:data.today,slot:'WALK_IN',realName:name,age:26,gender:'女',cardId:owner.card,
    expectedFee:dr.fee,expectedDoctor:dr.name,expectedDepartment:dr.department
  }})
  const {visit}=await call(patient,'/payments/'+reg.tradeNo+'/ticket',{})
  const path='/visits/'+visit.id
  await call(patient,'/appointments/'+visit.id+'/check-in',{revision:visit.bookingRevision})

  return {name,data,owner,call,staff,pay,visit,path,dr}
}

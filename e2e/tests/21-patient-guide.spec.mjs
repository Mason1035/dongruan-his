import { test, expect } from '@playwright/test'
import { apiOk, registerSamplePatient } from './helpers.mjs'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

const button = (p,name) => p.getByRole('button',{ name,exact:true })
const shots = process.env.HIS_GUIDE_SHOTS
async function shot(p,label) {
  if (!shots) return
  mkdirSync(shots,{recursive:true})
  await p.screenshot({ path:resolve(shots,'mobile-'+label+'.png'),animations:'disabled' })
}
async function ready(page) {
  await button(page,'智能导诊').click()
  const guide = page.locator('.patient-guide')
  await expect(guide.locator('.pg-steps button')).toHaveCount(6)
  return guide
}
async function layout(guide) {
  for (const part of ['.feed','.pg','.pg-steps button','.pg-now','form']) {
    expect(await guide.locator(part).evaluateAll(nodes=>nodes.filter(x=>x.scrollWidth > x.clientWidth+1).length),part).toBe(0)
  }
  const short = await guide.locator('button:visible').evaluateAll(ns=>ns.filter(n=>n.getBoundingClientRect().height<43.9).map(n=>n.textContent))
  expect(short).toEqual([])
  expect(await guide.getByLabel('发送').evaluate(n=>n.getBoundingClientRect().bottom<=innerHeight+1)).toBeTruthy()
}
async function send(guide,text) {
  await guide.getByLabel('输入就诊流程问题').fill(text)
  await button(guide,'发送').click()
  const reply = guide.locator('.conversation').last()
  await expect(reply).toContainText(text)
  await expect(reply).not.toContainText('正在查阅')
  return reply
}

test('移动问答 · 新卡、本机进度、大字与夜间、报到及报告跳转不代办',async({page})=>{
  const errors=[], requests=[]
  page.on('pageerror',e=>errors.push(e.message))
  page.on('request',r=>{ if (r.url().endsWith('/api/help')) requests.push(r.postDataJSON()) })
  await page.setViewportSize({width:320,height:667})
  await registerSamplePatient(page,{name:'问答新卡', password:'Guide-Sample-2026'})
  const guide = await ready(page)
  await expect(guide.locator('.pg-now')).toContainText('先选科室')
  await button(guide,'大字模式').click()
  await layout(guide)
  await shot(page,'320-large')
  await expect(await send(guide,'我现在该去哪？')).toContainText('先选科室')
  expect(requests).toHaveLength(0)
  await button(guide,'返回常见问题').click()
  await button(guide,'报告回诊').click()
  await button(guide,'报告只出了一份怎么办？').click()
  await expect(guide.locator('.conversation').last()).toContainText('已发布')
  expect(requests).toEqual([{question:'报告只出了一份怎么办？',useModel:false}])
  await shot(page,'320-answer')
  await button(guide,'打开查报告').click()
  await expect(page).toHaveURL(/#\/records\?section=reports$/)
  await expect(page.locator('.patient-section .tabs .on')).toHaveText('报告')
  await page.goBack()
  await expect(page.locator('.care-quick')).toBeVisible()
  await expect(guide).toHaveCount(0)
  await ready(page)
  await button(guide,'大字模式').click()
  await page.setViewportSize({width:320,height:345})
  await button(guide,'门诊缴费').click()
  await button(guide,'钱付了没看到号怎么办？').click()
  await expect(guide.locator('.conversation')).toContainText('不要再付')
  await layout(guide)
  await shot(page,'320-short')
  await button(guide,'打开就诊档案').click()
  await expect(page.locator('.patient-section .tabs .on')).toHaveText('全部')
  await page.setViewportSize({width:390,height:844})
  const nav = page.getByRole('navigation')
  await nav.getByRole('link',{name:'我的'}).click()
  const night=button(page,'夜间模式')
  if (await night.getAttribute('aria-pressed')!=='true') await night.click()
  await nav.getByRole('link',{name:'首页'}).click()
  await ready(page)
  await button(guide,'处方取药').click()
  await layout(guide)
  await shot(page,'390-night')
  await button(guide,'审方驳回了怎么办？').click()
  await expect(guide.locator('.conversation')).toContainText('不要取药')
  await button(guide,'查看处方').click()
  await expect(page.locator('.patient-section .tabs .on')).toHaveText('处方')
  await nav.getByRole('link',{name:'首页'}).click()
  await ready(page)
  await button(guide,'查看可约号源').click()
  await expect(page.locator('.booking-dialog')).toBeVisible()
  await page.goBack()
  await expect(page.locator('.booking-dialog')).toHaveCount(0)
  expect((await apiOk(page,'patient','/board')).visits).toHaveLength(0)
  expect(errors).toEqual([])
})

test('多诊室状态模拟 · 不展示外卡，切换和离线不残留，实时建议不发送给问答接口', async({page,context})=>{
  await page.setViewportSize({width:430,height:932})
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  await registerSamplePatient(page,{name:'就诊模拟',password:'Guide-Sample-2026'})
  const board=await apiOk(page,'patient','/board')
  const visit={ id:701, patientId:board.actor.patientId, visitDay:board.today, queueNo:201, realName:'就诊模拟',
    doctorId:board.doctors[0].id, visitState:'CALLED', slotCode:'WALK_IN',skippedCount:0, updatedAt:board.today+'T09:10:00' }
  board.visits=[{...visit,id:702,queueNo:202,doctorId:board.doctors[1].id,visitState:'IN_VISIT'},
    {...visit,id:703,patientId:visit.patientId+9,queueNo:999,realName:'错误就诊人'}, visit]
  board.orders=[{ id:901,itemId:1,registerId:702,kind:'RX',rxStage:'READY',itemName:'教学药品',orderState:'PAID',unitPrice:1680,quantity:1,updatedAt:visit.updatedAt }]
  await page.route('**/api/board*',route=>route.fulfill({json:{status:200,list:board}}))
  await page.reload()
  let requests=0
  page.on('request',r=>{if (r.url().endsWith('/api/help')) requests++})
  const guide=await ready(page)
  await expect(guide.locator('.pg-now h2')).toContainText('A201')
  await expect(guide).not.toContainText('A999')
  await expect(guide.locator('.pg-now option')).toHaveCount(2)
  await layout(guide)
  await shot(page,'430-called')
  await expect(await send(guide,'下一步')).toContainText('A201')
  await context.setOffline(true)
  try {
    await expect(guide).not.toContainText('A201')
    await expect(guide.locator('.pg-now')).toContainText('待同步')
    await expect(guide.locator('.pg-go')).toHaveCount(0)
  } finally {await context.setOffline(false)}
  await expect(guide.locator('.pg-now h2')).toContainText('A201')
  await guide.getByLabel('选择本次就诊').selectOption('702')
  await expect(guide.locator('.conversation')).toHaveCount(0)
  await expect(guide.locator('.pg-now h2')).toContainText('药房')
  await expect(button(guide,'处方取药')).toHaveAttribute('aria-pressed','true')
  await button(guide,'定位门诊药房').click()
  await expect(page).toHaveURL(/#\/guide\?to=/)
  await expect(guide).toHaveCount(0)
  expect(requests).toBe(0)
  expect(errors).toEqual([])
})

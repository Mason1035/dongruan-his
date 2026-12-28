import { test, expect } from '@playwright/test'
import { apiOk, apiCall, loginViaUI, makeRequestKey } from './helpers.mjs'
import { join } from 'node:path'

const priceUrl = '/admin/medicine-prices'
const button = (parent,name) => parent.getByRole('button',{name,exact:true})

test('运营调价核对、历史与旧版本拦截，药房只能查看当前售价', async ({page,context})=>{
  const errors = []
  page.on('pageerror',e=>errors.push(e.message))
  context.on('page',p=>p.on('pageerror',e=>errors.push(e.message)))
  page.setDefaultTimeout(14000)
  await page.setViewportSize({width:1366,height:768})
  await loginViaUI(page,'/admin','M001','Demo-2026-M001')
  const table = page.locator('.prices')
  const panel = page.locator('.price-detail:visible')
  const latest = async()=>apiOk(page,'admin',priceUrl)
  const initial = (await latest()).find(r=>r.code==='CN0005')
  expect(initial).toBeTruthy()
  const one = priceUrl+'/'+initial.id
  const old = initial.priceFen
  const proposed = old+1
  const currency = value=>'¥'+(value/100).toFixed(2)
  const pharmacy = await context.newPage()
  await loginViaUI(pharmacy,'/workbench','P001','Demo-2026-P001')
  await expect(pharmacy.getByRole('link',{name:'药品调价'})).toHaveCount(0)
  expect((await apiCall(pharmacy,'workbench',priceUrl)).status).toBe(403)
  await page.bringToFront()
  await page.getByRole('link',{name:'药品调价',exact:true}).click()
  await table.getByLabel('检索药品').fill(initial.code+' '+initial.manufacturer)
  await expect(table.locator('tbody tr')).toHaveCount(1)
  await expect(table.locator('tbody')).toContainText(currency(old))
  const reason = '隔离库存核价演练'
  const update = (revision,oldFen,newFen)=>({
    method:'PUT',body:{revision,oldFen,newFen,reason,requestKey:makeRequestKey('quote')},
  })
  try {
    await button(table,'调价与记录').click()
    await expect(panel).toContainText(initial.spec)
    await panel.getByLabel('调价原因').fill(reason)
    const value = panel.getByLabel(/新单价/)
    for(const invalid of ['0','1.004',(old/100).toFixed(2)]) {
      await value.fill(invalid)
      await expect(button(panel,'核对新单价')).toBeDisabled()
    }
    await value.fill((proposed/100).toFixed(2))
    await button(panel,'核对新单价').click()
    const dialog=page.locator('.el-message-box:visible')
    for(const phrase of [initial.name,initial.code,currency(old),currency(proposed),'已开单价保持不变']) {
      await expect(dialog).toContainText(phrase)
    }
    await button(dialog,'确认调价').click()
    await expect(panel).toHaveCount(0)
    await table.getByLabel('只看调过价的药品').check()
    await expect(table.locator('tbody')).toContainText(currency(proposed))
    expect((await apiCall(page,'admin',one,update(initial.revision,old,old+2))).status).toBe(409)
    await button(table,'调价与记录').click()
    await expect(panel.locator('.price-history').first()).toContainText(reason)
    await expect(panel.locator('.price-history').first()).toContainText('M001')
    if(process.env.HIS_ARTS) await page.screenshot({path:join(process.env.HIS_ARTS,'clinical-price-1366.png')})
    const med = (await apiOk(pharmacy,'workbench','/board')).drugs.find(d=>d.id===initial.id)
    expect(med.priceFen).toBe(proposed)
  } finally {
    const fresh = (await latest()).find(r=>r.id===initial.id)
    if(fresh.priceFen===proposed) await apiOk(page,'admin',one,update(fresh.revision,proposed,old))
  }
  expect((await latest()).find(d=>d.id===initial.id).priceFen).toBe(old)
  expect(errors).toEqual([])
})

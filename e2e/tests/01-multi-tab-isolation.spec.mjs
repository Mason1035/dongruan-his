import { test, expect } from '@playwright/test'
import { apiCall, apiOk, getTabSelector, loginViaUI } from './helpers.mjs'

test.describe('同浏览器多标签不同身份隔离', () => {
  test('5 个标签页共享浏览器 Cookie Jar，身份互不覆盖且退出互不影响', async ({ context }) => {
    const pPatient = await context.newPage()
    const pReg = await context.newPage()
    const pDoc1 = await context.newPage()
    const pDoc7 = await context.newPage()
    const pMgr = await context.newPage()

    // 同一浏览器上下文内分别登录患者、挂号收费、两位呼吸科医生与运营管理员
    await loginViaUI(pPatient, '/patient', '1', 'Sample-2026-1')
    await loginViaUI(pReg, '/workbench', 'R001', 'Demo-2026-R001')
    await loginViaUI(pDoc1, '/workbench', 'D001', 'Demo-2026-D001')
    await loginViaUI(pDoc7, '/workbench', 'D007', 'Demo-2026-D007')
    await loginViaUI(pMgr, '/admin', 'M001', 'Demo-2026-M001')

    // 校验各标签页 selector 互不相同（尤其是同入口 /workbench 下的三个标签页）
    const selPatient = await getTabSelector(pPatient, 'patient')
    const selReg = await getTabSelector(pReg, 'workbench')
    const selDoc1 = await getTabSelector(pDoc1, 'workbench')
    const selDoc7 = await getTabSelector(pDoc7, 'workbench')
    const selMgr = await getTabSelector(pMgr, 'admin')
    expect(new Set([selPatient, selReg, selDoc1, selDoc7, selMgr]).size).toBe(5)

    // 校验浏览器上下文中存在 5 个独立的 HttpOnly dr_<selector> Cookie
    const cookies = await context.cookies()
    for (const sel of [selPatient, selReg, selDoc1, selDoc7, selMgr]) {
      const matched = cookies.find((c) => c.name === 'dr_' + sel)
      expect(matched, `Missing session cookie`).toBeTruthy()
      expect(matched.httpOnly).toBe(true)
      expect(matched.sameSite).toBe('Strict')
    }

    // 校验每个标签页真实 /api/board 返回的身份严格对应本人
    const checkIdentities = async () => {
      const bPat = await apiOk(pPatient, 'patient', '/board')
      const bReg = await apiOk(pReg, 'workbench', '/board')
      const bDoc1 = await apiOk(pDoc1, 'workbench', '/board')
      const bDoc7 = await apiOk(pDoc7, 'workbench', '/board')
      const bMgr = await apiOk(pMgr, 'admin', '/board')

      expect(bPat.actor.role).toBe('PATIENT')
      expect(bPat.actor.patientId).toBe(1)
      expect(bReg.actor.role).toBe('REG')
      expect(bReg.actor.account).toBe('R001')
      expect(bDoc1.actor.role).toBe('DOCTOR')
      expect(bDoc1.actor.account).toBe('D001')
      expect(bDoc1.actor.doctorId).toBe(1)
      expect(bDoc7.actor.role).toBe('DOCTOR')
      expect(bDoc7.actor.account).toBe('D007')
      expect(bDoc7.actor.doctorId).toBe(7)
      expect(bMgr.actor.role).toBe('MANAGER')
      expect(bMgr.actor.account).toBe('M001')
    }
    await checkIdentities()

    // 全部刷新页面后身份不串号、不丢失
    await Promise.all([
      pPatient.reload({ waitUntil: 'domcontentloaded' }),
      pReg.reload({ waitUntil: 'domcontentloaded' }),
      pDoc1.reload({ waitUntil: 'domcontentloaded' }),
      pDoc7.reload({ waitUntil: 'domcontentloaded' }),
      pMgr.reload({ waitUntil: 'domcontentloaded' }),
    ])
    await pPatient.locator('.care-app').waitFor({ state: 'visible' })
    await pReg.locator('.staff-console').waitFor({ state: 'visible' })
    await pDoc1.locator('.staff-console').waitFor({ state: 'visible' })
    await pDoc7.locator('.staff-console').waitFor({ state: 'visible' })
    await pMgr.locator('.ops').waitFor({ state: 'visible' })
    await checkIdentities()

    // 验证入口隔离：患者账号在 /workbench 登录必须被拒绝（403）
    const crossPortal = await apiCall(pReg, 'workbench', '/login', {
      method: 'POST',
      body: { account: '1', password: 'Sample-2026-1' },
    })
    expect(crossPortal.status).toBe(403)

    // 退出 R001 标签页，不影响患者和医生标签页会话
    const logoutRes = await apiCall(pReg, 'workbench', '/logout', { method: 'POST', body: {} })
    expect(logoutRes.status).toBe(200)
    const afterLogoutReg = await apiCall(pReg, 'workbench', '/board')
    expect(afterLogoutReg.status).toBe(401)

    const stillPat = await apiOk(pPatient, 'patient', '/board')
    const stillDoc1 = await apiOk(pDoc1, 'workbench', '/board')
    const stillDoc7 = await apiOk(pDoc7, 'workbench', '/board')
    const stillMgr = await apiOk(pMgr, 'admin', '/board')
    expect(stillPat.actor.patientId).toBe(1)
    expect(stillDoc1.actor.account).toBe('D001')
    expect(stillDoc7.actor.account).toBe('D007')
    expect(stillMgr.actor.account).toBe('M001')
  })
})

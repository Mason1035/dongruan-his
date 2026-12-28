import { defineConfig } from '@playwright/test'
import fs from 'node:fs'

// Keep mutable fixtures on a dedicated loopback instance.
const port = process.env.HIS_TEST_PORT || '18763'
if (!/^\d{4,5}$/.test(port) || Number(port) < 1024 || Number(port) > 65535 || ['8092', '8093', '8094', '8095', '8096'].includes(port))
  throw new Error('请单独启动本地测试实例，使用独立的回环端口。')
const macChrome = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
const executablePath = process.env.CHROME_PATH || (fs.existsSync(macChrome) ? macChrome : undefined)

export default defineConfig({
  globalSetup: './guard.mjs',
  testDir: './tests',
  testMatch: '*.spec.mjs',
  workers: 1,
  fullyParallel: false,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 12_000 },
  reporter: [['list']],
  use: {
    baseURL: 'http://127.0.0.1:' + port,
    trace: 'off',
    screenshot: 'off',
    viewport: { width: 1280, height: 800 },
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
    launchOptions: executablePath ? { executablePath } : {},
  },
})

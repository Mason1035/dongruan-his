import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'

const web = new URL('../../web/', import.meta.url)
const modules = createRequire(new URL('package.json', web))
const ts = modules('typescript')
function load(name, stubs = {}, env = {}) {
  const src = readFileSync(new URL(name, web), 'utf8')
    .replaceAll('import.meta.env.MODE', "'patient-app'")
  const js = ts.transpileModule(src, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText
  const exports = {}
  const require = key => {
    if (Object.hasOwn(stubs, key)) return stubs[key]
    if (key === 'vue') return modules(key)
    throw Error('Unexpected dependency ' + key)
  }
  new Function('exports', 'require', ...Object.keys(env), js)(exports, require, ...Object.values(env))
  return exports
}

test('固定患者入口，同时校验登录、切卡、刷新时收到的身份', async () => {
  const events = [], storage = new Map()
  let actor = {role:'PATIENT', patientId:1}
  const api = load('src/api.ts', {axios: {
    create: () => async req => {
      assert.equal(req.headers['X-Portal'], 'patient')
      return {data:{status:200, list:{actor}}}
    },
    isAxiosError: () => false,
  }}, {
    window: {dispatchEvent: e => events.push(e.type)},
    location: {pathname: '/admin'},
    sessionStorage: {
      getItem: k => storage.get(k), setItem: (k,v) => storage.set(k,v), removeItem: k => storage.delete(k),
    },
  })
  assert.equal(api.portal, 'patient')
  for (const path of ['/login', '/account/switch', '/board?day=2030-01-20']) {
    actor = {role:'PATIENT', patientId:1}
    assert.equal((await api.api(path)).actor, actor)
    for (const role of ['ADMIN', 'MANAGER', 'DOCTOR', 'NURSE', 'REG', 'PHARMACY', 'ROOT', undefined]) {
      actor = role ? {role} : null
      api.signIn('test-only')
      await assert.rejects(api.api(path), /仅限患者/)
      assert.equal(api.token(), '')
      assert.equal(events.at(-1), 'session-expired')
    }
  }
  api.signIn('new-session')
  await assert.rejects(api.apiFor('previous-session', '/board'), /仅限患者/)
  assert.equal(api.token(), 'new-session')
  api.clear()
  assert.equal(storage.size, 0)
})

test('Android 文件通道仅导出主动选择的单据，浏览器保留自己的下载行为', async () => {
  const listeners = {}, sent = [], errors = []
  const window = {addEventListener: (event, fn) => { listeners[event] = fn }}
  window.top = window
  const document = {addEventListener: window.addEventListener, documentElement:{classList:{add(){}}}}
  class Link {
    constructor(href, download) { this.href = href; this.download = download }
    closest() { return this }
  }
  class Reader {
    async readAsDataURL(blob) {
      this.result = 'data:application/octet-stream;base64,' + Buffer.from(await blob.arrayBuffer()).toString('base64')
      this.onload()
    }
  }
  const client = load('patient-app/native.ts', {
    '../src/theme': {night:modules('vue').ref(false)},
    '../src/utils': {problem: e => errors.push(e)},
  }, {window, document, HTMLAnchorElement:Link, Element:Link, FileReader:Reader})
  let intercepted = false
  async function click(file, name) {
    intercepted = false
    const url = typeof file === 'string' ? file : URL.createObjectURL(file)
    try { await listeners.click({target:new Link(url,name),preventDefault(){intercepted=true}}) }
    finally { if (url.startsWith('blob:')) URL.revokeObjectURL(url) }
  }
  const ics = load('src/appointments.ts').reminder('2030-07-10','10:00')
  assert.ok(ics.includes('BEGIN:VCALENDAR'))
  const reminder = new Blob([ics],{type:'text/calendar'})
  await click(reminder,'demo.ics')
  assert.equal(intercepted,false)
  const port = {postMessage: msg => sent.push(msg)}
  listeners.message({data:'unrelated',ports:[port]})
  assert.equal(client.nativeReady.value,false)
  listeners.message({data:'dr-patient-v1',ports:[port]})
  assert.equal(sent.shift(),'light')
  await click(reminder,'demo.ics')
  assert.equal(intercepted,true)
  const wire = sent.shift()
  assert.ok(wire.startsWith('file:ics:'))
  assert.equal(Buffer.from(wire.slice(9),'base64').toString(),ics)
  await click(new Blob(['%PDF-1.4\n%%EOF']), '单据.pdf')
  assert.ok(sent.shift().startsWith('file:pdf:'))
  await click(new Blob(['<svg/>']), '演示.svg')
  assert.ok(sent.shift().startsWith('file:svg:'))
  await click('https://example.invalid/file.pdf','demo.pdf')
  assert.equal(intercepted,false)
  await click(new Blob(['test']),'other.html')
  await click(new Blob([]),'blank.pdf')
  assert.equal(errors.length,2)
  assert.equal(sent.length,0)
})

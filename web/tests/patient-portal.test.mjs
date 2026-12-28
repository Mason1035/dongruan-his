import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'

const requireWeb = createRequire(new URL('../package.json', import.meta.url))
const { parse, compileScript } = requireWeb('vue/compiler-sfc')
const { defineComponent, reactive, nextTick, createRenderer, h } = requireWeb('vue')
const ts = requireWeb('typescript')
const Empty = defineComponent({ render: () => null })
const stub = (stubName) => defineComponent({
  inheritAttrs: false,
  setup(_, { attrs, slots }) { return () => h(stubName, { ...attrs }, slots.default?.()) },
})
// Compile the actual portal and render its tabs in memory. The test needs no browser or extra dependencies.
function renderPortal(client, route) {
  const filename = fileURLToPath(new URL('../src/views/PatientPortal.vue', import.meta.url))
  const descriptor = parse(readFileSync(filename, 'utf8'), { filename }).descriptor
  const { content } = compileScript(descriptor, { id: 'test-patient-portal', inlineTemplate: true })
  const js = ts.transpileModule(content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  }).outputText
  const imports = {
    vue: requireWeb('vue'), 'vue-router': { useRoute: () => route },
    '../store': { useHis: () => client },
    '../utils': { ticket: n => 'A' + n, money: n => String(n), states: { CALLED: '已叫号' } },
    '../appointments': { slotText: () => '当日现场号' },
    './arrival/arrival': requireWeb('./src/views/arrival/arrival.ts'),
    './Patient.vue': { __esModule: true, default: defineComponent({render: () => h('home-page')}) },
  }
  const exports = {}
  new Function('require', 'exports', js)(id => {
    if (id in imports) return imports[id]
    if (id.endsWith('.vue')) return { __esModule: true, default: Empty }
    throw new Error(id)
  }, exports)
  const node = (type, text = '') => ({ type, text, children: [], props: {} })
  function remove(el) {
    if (!el.parent) return
    const index = el.parent.children.indexOf(el)
    if (index >= 0) el.parent.children.splice(index, 1)
  }
  const renderer = createRenderer({
    createText: text => node('text', text),
    createComment: () => node('comment'),
    createElement: type => node(type),
    setElementText(el, text) { el.text = text; el.children = [] },
    setText(el, text) { el.text = text },
    patchProp(el, key, _old, value) { el.props[key] = value },
    insert(el, parent, anchor) {
      remove(el)
      el.parent = parent
      if (!anchor) parent.children.push(el)
      else parent.children.splice(parent.children.indexOf(anchor), 0, el)
    },
    remove, parentNode: el => el.parent, nextSibling: el => el.parent?.children[el.parent.children.indexOf(el) + 1],
  })
  const root = node('root')
  const app = renderer.createApp(exports.default)
  app.component('I', Empty)
  app.component('RouterLink', stub('link'))
  app.mount(root)
  const all = n => [n, ...n.children.flatMap(all)]
  return {
    home: () => all(root).filter(v => v.type === 'home-page'),
    text: () => all(root).map(v => v.text).join(''),
    get: cls => all(root).filter(v => v.props.class?.split?.(' ').includes(cls)),
    unmount: () => app.unmount(),
  }
}

test('就诊档案断网立即隐藏叫号，切页仍保持断线，等本人的新数据到达才恢复', async () => {
  const online = { onLine: true }
  const events = new EventTarget()
  const prior = Object.getOwnPropertyDescriptor(globalThis, 'navigator')
  Object.defineProperty(globalThis, 'navigator', { value: online, configurable: true })
  globalThis.window = events
  let syncs = 0
  const visit = { id: 1, patientId: 11, queueNo: 345, visitDay: '2026-12-27', visitState: 'CALLED', doctorId: 3 }
  const client = reactive({
    offline: false, visits: [{ ...visit }], orders: [], today: visit.visitDay,
    board: { actor: { patientId: 11, ownerId: 11 }, profile: { realName: '测试本人' }, messages: [], settings: {}, doctors: [] },
    doctor: id => id === 3 ? { id, room: '3F · 301', name: '模拟', department: '内科' } : undefined,
    refresh() { syncs++ }, unpaidFor: () => [],
  })
  const route = reactive({ params: { page: 'records' } })
  const portal = renderPortal(client, route)
  try {
    assert.equal(portal.get('callout').length, 1)
    assert.match(portal.text(), /A345/)
    online.onLine = false
    events.dispatchEvent(new Event('offline'))
    await nextTick()
    assert.equal(portal.get('callout').length, 0)
    assert.doesNotMatch(portal.text(), /已叫号|请前往/)
    route.params.page = 'patient'
    await nextTick()
    assert.equal(client.offline, true)
    assert.equal(portal.get('callout').length, 0)
    assert.equal(portal.home()[0].props.disconnected, true)
    route.params.page = 'records'
    online.onLine = true
    events.dispatchEvent(new Event('online'))
    await nextTick()
    assert.equal(syncs, 1)
    assert.match(portal.text(), /正在重新同步/)
    assert.equal(portal.get('callout').length, 0)
    client.visits = [{ ...visit, doctorId: -1 }]
    client.offline = false
    await nextTick()
    assert.match(portal.text(), /现场大屏/)
    assert.doesNotMatch(portal.text(), /undefined|请前往/)
    client.board.actor.patientId = 12
    await nextTick()
    assert.equal(portal.get('callout').length, 0)
    assert.equal(portal.get('file-row').length, 0)
    assert.doesNotMatch(portal.text(), /A345/)
  } finally {
    portal.unmount()
    events.dispatchEvent(new Event('online'))
    delete globalThis.window
    if (prior) Object.defineProperty(globalThis, 'navigator', prior)
    else delete globalThis.navigator
    assert.equal(syncs, 1)
  }
})

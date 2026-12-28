import { checkDigit } from '../identity'
import { reactive } from 'vue'
import { api } from '../api'
import { roles, requestKey, kinds } from '../utils'
import { usableStock, type Board, type Detail, type Kind, type Role } from '../types'
import type { Channel, Checkout } from '../payments'

type Staff = Exclude<Role, 'MANAGER' | 'ADMIN' | 'PATIENT'>
type Tech = Exclude<Kind, 'RX'>
type Step = { desk: Staff; label: string; run: () => Promise<unknown> }

// Local, opt-in exercise. All changes go through the exact same role gates, stock checks and
// payment confirmations as a manual visit. No controls for altering existing visits.
function newCase(day: string) {
  let closed = false,
    id = 0
  const suffix = requestKey().slice(-5)
  // Deliberately non-issued area 5199xx, reserved for the local teaching exercise.
  const sample = '5199' + (10 + Math.floor(Math.random() * 90)) + (Number(day.slice(0, 4)) - 26)
    + '0101' + String((1 + Math.floor(Math.random() * 499)) * 2).padStart(3, '0')
  const instruction = '课堂演练 ' + suffix
  const visit = () => '/visits/' + id
  const lines = new Map<Kind, number>()
  // A local root walkthrough is always attributed to its actual operator.
  async function send<T = unknown>(_role: Staff, url: string, body?: unknown, method?: string) {
    if (closed) throw new Error('演练已结束')
    const value = await api<T>(url, body, method)
    if (closed) throw new Error('演练已结束')
    return value
  }
  function line(kind: Kind) {
    const value = lines.get(kind)
    if (!value) throw new Error('演练项目未找到，请人工核对')
    return value
  }
  async function collect(channel: Channel, kind?: Kind) {
    const key = requestKey()
    const target = kind
      ? { registerId: id, orderId: line(kind) }
      : {
          registration: {
            realName: '演练' + suffix,
            idNumber: sample + checkDigit(sample),
            gender: '女',
            age: 26,
            doctorId: 2,
            day,
            requestKey: key,
          },
        }
    const pending = await send<Checkout>('REG', '/payments', { ...target, channel, requestKey: key })
    const result = await send<Checkout>('REG', '/payments/' + pending.trade.tradeNo + '/simulate', {
      result: 'SUCCESS',
    })
    if (result.trade.payState !== 'SUCCESS') throw new Error(result.trade.reason || '该笔模拟收款未完成')
    if (!kind) id = result.trade.registerId
  }
  const file = () => send<Detail>('DOCTOR', visit())
  async function prescribe(kind: Kind, itemId: number) {
    await send('DOCTOR', visit() + '/orders', {
      kind,
      itemId,
      quantity: 1,
      instruction,
      ...(kind === 'RX' ? {
        reviewed: true, noteRevision: (await file()).note?.revision,
        usage: { route: '课堂演示用法', dose: '模拟单次用量', frequency: '模拟频次', days: 1 },
      } : {}),
      requestKey: requestKey(),
    })
    const created = (await file()).orders.find(
      (o) => o.kind === kind && o.itemId === itemId && o.instruction === instruction,
    )
    if (!created) throw new Error('新项目尚未同步，请查看就诊详情')
    lines.set(kind, created.id)
  }
  const move = (action: string) => send('DOCTOR', visit() + '/transition', { action })
  const note = (revision: number, diagnosis = '') =>
    send('DOCTOR', visit() + '/note', { complaint: '教学复诊', revision, diagnosis }, 'PUT')
  const orderPath = (kind: Kind) => visit() + '/orders/' + line(kind)
  const report = (desk: Tech): Step => ({
    desk,
    label: '完成' + kinds[desk] + '并提交结果',
    run: () => send(desk, orderPath(desk), { action: 'report', text: kinds[desk] + '教学记录，已执行' }),
  })
  const steps: Step[] = [
    { desk: 'REG', label: '挂号并模拟微信收款', run: () => collect('WECHAT') },
    {
      desk: 'DOCTOR',
      label: '接诊并保存门诊病历',
      run: async () => {
        await move('start')
        await note(0)
      },
    },
    {
      desk: 'DOCTOR',
      label: '开立检查、检验和处置申请',
      run: async () => {
        await prescribe('CHECK', 1)
        await prescribe('LAB', 5)
        await prescribe('TREAT', 9)
      },
    },
    {
      desk: 'REG',
      label: '分别收取三项医技费用',
      run: async () => {
        await collect('WECHAT', 'CHECK')
        await collect('ALIPAY', 'LAB')
        await collect('CASH', 'TREAT')
      },
    },
    report('CHECK'),
    report('LAB'),
    report('TREAT'),
    {
      desk: 'DOCTOR',
      label: '核对三份结果并确认诊断',
      run: async () => {
        const record = await file()
        if (
          !(['CHECK', 'LAB', 'TREAT'] as const).every((kind) =>
            record.orders.some((o) => o.id === line(kind) && o.orderState === 'DONE' && o.report),
          )
        )
          throw new Error('尚有医技结果未提交')
        await note(1, '模拟随访')
        await send('DOCTOR', visit() + '/diagnosis', { revision: 2 })
      },
    },
    { desk: 'DOCTOR', label: '选择在库药品，开立一份教学处方', run: async () => {
      const board = await send<Board>('DOCTOR', '/board')
      const drug = board.drugs?.find(d => usableStock(d) > 0)
      if (!drug) throw new Error('没有可用药品，请核对库存与有效期')
      await prescribe('RX', drug.id)
    } },
    { desk: 'REG', label: '收取处方费用并预留库存', run: () => collect('ALIPAY', 'RX') },
    {
      desk: 'PHARMACY',
      label: '审方、调配、复核并发药',
      run: async () => {
        for (const action of ['reviewRx', 'prepareRx', 'checkRx', 'dispense']) {
          await send('PHARMACY', orderPath('RX'), { action })
        }
      },
    },
    { desk: 'DOCTOR', label: '核对全部待办，完成结诊', run: () => move('finish') },
    {
      desk: 'PHARMACY',
      label: '退药入库，原路退款',
      run: () => send('PHARMACY', orderPath('RX'), { action: 'return', text: '课堂演练退药核对' }),
    },
  ]
  function close() {
    closed = true
  }
  return {
    steps,
    close,
    get id() {
      return id
    },
  }
}

export function useRehearsal(sync: (id: number) => Promise<void>) {
  const state = reactive({
    running: false,
    paused: false,
    active: false,
    working: false,
    index: 0,
    total: 0,
    caption: '',
    error: '',
  })
  let current: ReturnType<typeof newCase> | undefined
  let timer = 0
  function halt() {
    clearTimeout(timer)
    current?.close()
    current = undefined
    state.running = state.active = state.working = false
  }
  function begin(day: string) {
    if (current) return
    current = newCase(day)
    Object.assign(state, {
      active: true,
      running: true,
      paused: false,
      working: false,
      index: 0,
      total: current.steps.length,
      caption: '',
      error: '',
    })
    void next()
  }
  function pause() {
    if (!state.running) return
    state.paused = !state.paused
    clearTimeout(timer)
    if (!state.paused && !state.working) void next()
  }
  async function next() {
    clearTimeout(timer)
    const lesson = current
    const step = lesson?.steps[state.index]
    if (!lesson || !step || !state.running || state.working) return
    if (document.hidden) {
      state.paused = true
      return
    }
    state.working = true
    state.caption = roles[step.desk] + ' · ' + step.label
    try {
      await step.run()
      if (lesson !== current) return
      await sync(lesson.id)
      if (lesson !== current) return
      state.index++
      if (state.index === lesson.steps.length) {
        state.running = false
        lesson.close()
      } else if (!state.paused) {
        timer = window.setTimeout(next, 3200)
      }
    } catch (e) {
      if (lesson !== current) return
      state.running = false
      state.error = e instanceof Error ? e.message : '请核对本次就诊进度'
      lesson.close()
      if (lesson.id) await sync(lesson.id).catch(() => {})
    } finally {
      if (lesson === current) state.working = false
    }
  }
  return { state, begin, next, pause, halt }
}

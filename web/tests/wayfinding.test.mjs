import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  bays,
  buildRouteSegments,
  door,
  entrance,
  lift,
  lobby,
  places,
  ramp,
  resolveLocation,
  routePoints,
  searchPlaces,
  stairs,
} from '../src/views/wayfinding/wayfindingData.ts'
import { Box3, Matrix4, Vector3 } from 'three'
import { buildFloor } from '../src/views/wayfinding/floorModel.ts'
import { placeLabels } from '../src/views/wayfinding/labels.ts'

const doctors = [
  { id: 7, name: '示例甲', department: '呼吸内科', room: '3F · 301' },
  { id: 8, name: '示例乙', department: '呼吸内科', room: '3F · 302' },
  { id: 9, name: '示例丙', department: '眼科', room: '新楼 · 406' },
]
const services = [
  { name: '血常规', destination: '2F · 检验区' },
  { name: '超声', destination: '新楼 · 检查区' },
]
const resolve = (to, clinic = '') => resolveLocation(to, clinic, doctors, services)

test('就诊入口按医生或实际办理地点定位，门诊楼外的安排不能误导到同名房间', () => {
  assert.equal(resolve('').place, lobby)
  assert.equal(resolve('呼吸内科').place.floor, 3)
  assert.equal(resolve('眼科', '7').place.name, '呼吸内科')
  assert.equal(resolve('1F · 门诊药房').place.slot, 2)
  assert.equal(resolve('2F · 检验区').place.name, '检验区')
  for (const clinic of ['10', '0x07', '7.0', '7e0', '7,8']) {
    assert.equal(resolve('候诊大厅', clinic).place, undefined)
  }
  for (const to of ['眼科', '新楼 · 检查区', '未收录', '3F · 检验区']) {
    assert.equal(resolve(to).place, undefined)
  }
  assert.deepEqual(resolve('', '9').locations, ['示例丙 · 新楼 · 406'])
  assert.deepEqual(resolve('新楼 · 检查区').locations, ['新楼 · 检查区'])
  const split = [...doctors, { ...doctors[0], id: 10, room: '新楼 · 308' }]
  assert.equal(resolveLocation('呼吸内科', '', split, services).place, undefined)
  assert.equal(resolveLocation('', '7', split, services).place.floor, 3)
})

test('按全角诊室号、医生、项目、科室和楼层搜索，合并同科结果，排除调离的诊室和项目', () => {
  const results = (text) => searchPlaces(text, doctors, services)
  const names = (text) => results(text).map((r) => r.place.name)
  assert.deepEqual(names(' ３０１ '), ['呼吸内科'])
  assert.deepEqual(names(' 3f · ３０２ '), ['呼吸内科'])
  assert.deepEqual(names('示例'), ['呼吸内科'])
  assert.match(results('示例')[0].detail, /示例甲 301、示例乙 302/)
  assert.deepEqual(names('血常规'), ['检验区'])
  assert.deepEqual(names('心血管'), ['心血管内科'])
  assert.deepEqual(names('医技中心'), ['检查区', '检验区', '处置区'])
  for (const q of ['超声', '示例丙', '406', '·· ', '未收录']) assert.deepEqual(names(q), [])
})

test('精确诊室号优先于项目编号和姓名中的数字，保留同诊室医生与完整项目名搜索', () => {
  const staff = [
    ...doctors,
    { ...doctors[0], id: 10, name: '同室医生' },
    { id: 11, name: '演示301甲', department: '消化内科', room: '3F · 3012' },
  ]
  const items = [...services, { name: '演示检验430148', destination: '2F · 检验区' }]
  const results = (term) => searchPlaces(term, staff, items)
  for (const term of ['301', '３０１', '3F · 301']) {
    const hits = results(term)
    assert.deepEqual(hits.map((r) => r.place.name), ['呼吸内科'])
    assert.equal(hits[0].detail, '示例甲 301、同室医生 301')
  }
  assert.equal(results('演示检验430148')[0].place.name, '检验区')
  assert.equal(results('430148')[0].place.name, '检验区')
  assert.equal(results('演示301')[0].place.name, '消化内科')
  assert.deepEqual(results('406'), [])
})

for (const mode of ['standard', 'accessible']) {
  test(`${mode} · 12 个地点的文字、每层起终点、转乘和路线方向一致`, () => {
    assert.equal(new Set(places.map((p) => p.name)).size, 12)
    const accessible = mode === 'accessible'
    const from = accessible ? ramp : entrance
    const transfer = accessible ? lift : stairs
    for (const place of places) {
      const { floor: targetFloor, slot } = place
      const path = (floor) => routePoints({ floor, targetFloor, slot, mode })
      const steps = buildRouteSegments(place, mode)
      assert.equal(steps[0].floor, 1)
      assert.equal(steps.at(-1).floor, targetFloor)
      assert.ok(steps.at(-1).title.includes(place.name))
      assert.match(steps[0].title, accessible ? /坡道/ : /正门/)
      assert.deepEqual(path(1)[0], from)
      assert.deepEqual(path(targetFloor).at(-1), [bays[slot], door])
      if (targetFloor > 1) {
        assert.deepEqual(path(1).at(-1), transfer)
        assert.deepEqual(path(targetFloor)[0], transfer)
        assert.match(steps[1].title, accessible ? /直梯/ : /扶梯/)
        assert.ok(steps[1].title.includes(targetFloor + 'F'))
      }
      for (let f = 1; f <= 4; f++) {
        const points = path(f)
        if (f !== 1 && f !== targetFloor) assert.deepEqual(points, [])
        for (let i = 1; i < points.length; i++) {
          const [x, z] = points[i],
            [a, b] = points[i - 1]
          assert.notEqual(x === a, z === b, '每段沿一条走廊前进，不能斜穿或原地停留')
        }
      }
    }
  })
}

test('窄屏大字下三块科室名牌随视角排布，不能重叠、越界或被设施标志挤掉', () => {
  const w = 286,
    h = 225
  for (let deg = 0; deg < 360; deg += 5) {
    const angle = (deg * Math.PI) / 180
    const anchors = [75, 75, 92].map((width, id) => ({
      id,
      w: width,
      h: 29,
      priority: 0,
      x: 171 + (id - 1) * 78 * Math.cos(angle),
      y: 68 + (id - 1) * 54 * Math.sin(angle),
    }))
    anchors.push({ id: 3, w: 89, h: 25, priority: 2, x: 132, y: 189 })
    anchors.push({ id: 4, w: 45, h: 25, priority: 0, x: 157, y: 185 })
    const layout = placeLabels(anchors, w, h)
    for (const id of [0, 1, 2, 3]) assert.ok(layout.has(id), `${deg}°，标注 ${id}`)
    const rects = [...layout.values()]
    for (const [i, a] of rects.entries()) {
      assert.ok(a.x >= 0 && a.y >= 0 && a.x + a.w <= w && a.y + a.h <= h)
      for (const b of rects.slice(0, i)) {
        assert.ok(a.x + a.w <= b.x || b.x + b.w <= a.x || a.y + a.h <= b.y || b.y + b.h <= a.y)
      }
    }
  }
  const offscreen = { id: 1, w: 80, h: 27, x: -18, y: 50, priority: 0 }
  assert.equal(placeLabels([offscreen], w, h).size, 0)
})

test('实际三维模型 · 每层的路线中心均避开隔墙、座椅和设备', () => {
  for (let floor = 1; floor <= 4; floor++) {
    const model = buildFloor(floor)
    const pose = new Matrix4()
    const obstacles = []
    // Test the actual batched objects. The path is axis-aligned, so checking
    // each segment as a box is sufficient. Ignore floor tiles and entry steps.
    for (const mesh of model.children) {
      assert.ok(mesh.isInstancedMesh)
      mesh.geometry.computeBoundingBox()
      for (let i = 0; i < mesh.count; i++) {
        mesh.getMatrixAt(i, pose)
        assert.ok(pose.elements.every(Number.isFinite))
        const box = mesh.geometry.boundingBox.clone().applyMatrix4(pose)
        if (box.max.y > 0.08 && box.min.y <= 1.1) obstacles.push(box)
      }
    }
    assert.ok(obstacles.length > 0)
    for (const place of places) {
      for (const mode of ['standard', 'accessible']) {
        const points = routePoints({ floor, targetFloor: place.floor, slot: place.slot, mode })
        for (let i = 1; i < points.length; i++) {
          const [x, z] = points[i - 1],
            [u, v] = points[i]
          const segment = new Box3().setFromPoints([new Vector3(x, 0.1, z), new Vector3(u, 1, v)])
          segment.expandByVector(new Vector3(0.1, 0, 0.1))
          assert.ok(!obstacles.some((obj) => obj.intersectsBox(segment)), [floor, place.name, mode, i].join(' / '))
        }
      }
    }
  }
})

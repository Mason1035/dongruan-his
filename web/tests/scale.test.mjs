import { test } from 'node:test'
import assert from 'node:assert/strict'
import { bars, trendScale } from '../src/views/analytics/scale.ts'

test('退款日低于零线，金额很小时仍有不同的坐标', () => {
  for(const points of [[-100, 100],[-0.01,0,0.02],[-79.32],[-0.01, null, -0.03]]) {
    const scale=trendScale(points,[],false)
    assert(scale.fraction(0)>scale.fraction(points[0]))
    assert(scale.ticks.includes(0))
    assert.equal(new Set(scale.ticks).size,scale.ticks.length)
    for(const v of points.filter(v=>v!==null)) {
      const r=scale.fraction(v)
      assert(r>=-1e-6 && r<=1+1e-6)
    }
  }
  const range=bars([-80,20])
  assert.deepEqual([range.x(-80),range.width(-80),range.x(20),range.width(20)],[0,80,80,20])
})
test('候诊零分钟与无样本分开，曲线遇到缺口即断开', () => {
  const scale=trendScale([null,0,2,null,4,null],[],false)
  assert.deepEqual(scale.segments,[{start:1,values:[0,2]},{start:4,values:[4]}])
  assert.equal(trendScale([null,null],[],false).segments.length,0)
  assert(Number.isFinite(trendScale([0,0],[],true).fraction(0)))
})

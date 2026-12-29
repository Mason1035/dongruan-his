// All positions are local CSS pixels. A room's label remains above its bay;
// use measured dimensions so that large type and longer names also fit.
export interface Anchor {
  id: number
  x: number
  y: number
  w: number
  h: number
  priority: number
}
interface Rect {
  x: number
  y: number
  w: number
  h: number
}

const margin = 3
const clamp = (v: number, lo: number, hi: number) => Math.max(lo, Math.min(hi, v))

// At oblique angles use the axis with the most space. Pack forwards, then
// back from the edge; pushing only the last two names can hide the middle one.
function arrange(rooms: Rect[], axis: 'x' | 'y', size: number) {
  const dimension = axis === 'x' ? 'w' : 'h'
  const gap = axis === 'x' ? 4 : Math.max(6, 45 - rooms[0]!.h)
  if (rooms.reduce((sum, item) => sum + item[dimension] + gap, 2 * margin - gap) > size) return false
  rooms.sort((a, b) => a[axis] - b[axis])
  let edge = margin
  for (const item of rooms) {
    item[axis] = Math.max(item[axis], edge)
    edge = item[axis] + item[dimension] + gap
  }
  edge = size - margin
  for (let i = rooms.length - 1; i >= 0; --i) {
    const item = rooms[i]!
    item[axis] = Math.min(item[axis], edge - item[dimension])
    edge = item[axis] - gap
  }
  return true
}

export function placeLabels(anchors: Anchor[], width: number, height: number) {
  const shown = anchors.filter((a) => a.w && a.h && a.x >= 0 && a.y >= 0 && a.x <= width && a.y <= height)
  const result = new Map<number, Rect>()
  const at = (x: number, y: number, w: number, h: number) => ({
    x: Math.round(clamp(x, margin, width - w - margin)),
    y: Math.round(clamp(y, margin, height - h - margin)),
    w,
    h,
  })
  const rooms = shown.filter((a) => a.id < 3)
  for (const { id, x, y, w, h } of rooms) result.set(id, at(x - w / 2, y - h - 8, w, h))
  const boxes = [...result.values()]
  if (boxes.length > 1) {
    const dx = Math.abs(rooms[0]!.x - rooms.at(-1)!.x)
    const dy = Math.abs(rooms[0]!.y - rooms.at(-1)!.y)
    if (dx >= dy * 1.4) {
      if (!arrange(boxes, 'x', width)) arrange(boxes, 'y', height)
    } else if (!arrange(boxes, 'y', height)) arrange(boxes, 'x', width)
  }
  // Signs give way to rooms and the entrance. Never move an off-screen
  // destination to another room just to keep a label in view.
  const signs = shown.filter((a) => a.id >= 3).sort((a, b) => b.priority - a.priority)
  const offsets = [
    [0, 0],
    [-16, 0],
    [16, 0],
    [0, 14],
    [0, -14],
    [-28, 0],
    [28, 0],
  ] as const
  for (const { id, x, y, w, h } of signs) {
    for (const [dx, dy] of offsets) {
      const r = at(x - w / 2 + dx, y + (id === 3 ? 8 : 2) + dy, w, h)
      const clash = [...result.values()].some(
        (b) => r.x < b.x + b.w + 4 && r.x + w + 4 > b.x && r.y < b.y + b.h + 7 && r.y + h + 7 > b.y,
      )
      if (clash) continue
      result.set(id, r)
      break
    }
  }
  return result
}

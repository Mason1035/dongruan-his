import * as T from 'three'
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js'
import { bays, stairs } from './wayfindingData.ts'

// A single open storey, looking north from the entrance. Repeated pieces share
// one draw call per shape, including the furniture and the pharmacy shelves.
const white = 0xfafcff,
  trim = 0xc0d0e1,
  blue = 0x3279d5,
  mint = 0x14a596
const slate = 0x486486,
  dark = 0x244262,
  ice = 0xb5def2,
  oak = 0xf1c992
type Shape = 'box' | 'round' | 'cylinder' | 'leaf' | 'ring'
type Part = { matrix: T.Matrix4; color: number }

export function buildFloor(floor: number) {
  const batches = new Map<Shape, Part[]>()
  const pose = new T.Object3D()
  function add(
    color: number,
    x: number,
    y: number,
    z: number,
    w: number,
    h: number,
    d: number,
    shape: Shape = 'box',
    rx = 0,
    ry = 0,
    rz = 0,
  ) {
    pose.position.set(x, y, z)
    pose.scale.set(w, h, d)
    pose.rotation.set(rx, ry, rz)
    pose.updateMatrix()
    if (!batches.has(shape)) batches.set(shape, [])
    batches.get(shape)!.push({ matrix: pose.matrix.clone(), color })
  }
  function cross(x: number, y: number, z: number, size: number, color: number) {
    add(color, x, y, z, size * 0.35, size, 0.055, 'round')
    add(color, x, y, z, size, size * 0.35, 0.058, 'round')
  }
  function plant(x: number, z: number, scale = 1) {
    const s = scale
    add(white, x, 0.21 * s, z, 0.45 * s, 0.42 * s, 0.45 * s, 'cylinder')
    add(0x946955, x, 0.42 * s, z, 0.39 * s, 0.02 * s, 0.39 * s, 'cylinder')
    for (let i = 0; i < 8; i++) {
      const a = i * Math.PI * 0.25
      const h = (i % 3) * 0.15
      add(
        [0x157863, 0x42b383, 0x73cc91][i % 3]!,
        x + Math.sin(a) * 0.12 * s,
        (0.64 + h / 2) * s,
        z + Math.cos(a) * 0.12 * s,
        0.2 * s,
        (0.64 + h) * s,
        0.125 * s,
        'leaf',
        0,
        a,
        0.35 - h * 2,
      )
    }
  }
  function seats(x: number, z: number, count: number, color = 0x558ed9) {
    add(slate, x, 0.22, z, count * 0.68 - 0.18, 0.09, 0.1)
    for (const side of [-1, 1]) {
      add(slate, x + side * (count * 0.34 - 0.24), 0.12, z, 0.08, 0.24, 0.32)
    }
    for (let i = 0; i < count; i++) {
      const cx = x + 0.68 * (i - (count - 1) / 2)
      add(color, cx, 0.33, z, 0.62, 0.14, 0.58, 'round')
      add(color, cx, 0.61, z - 0.28, 0.62, 0.6, 0.12, 'round', -0.11)
      add(white, cx, 0.76, z - 0.206, 0.28, 0.04, 0.012)
    }
  }
  function computer(x: number, z: number, height: number) {
    add(slate, x, height + 0.16, z, 0.07, 0.34, 0.06)
    add(dark, x, height + 0.37, z, 0.59, 0.43, 0.08, 'round', -0.1)
    add(0x83d1ec, x, height + 0.37, z + 0.045, 0.5, 0.34, 0.02, 'round', -0.1)
    add(slate, x, height + 0.025, z + 0.29, 0.52, 0.045, 0.17, 'round')
  }
  function counter(x: number, z: number, accent: number) {
    add(trim, x, 0.42, z, 3.72, 0.82, 0.75, 'round')
    add(white, x, 0.52, z, 3.8, 0.84, 0.79, 'round')
    add(accent, x, 0.63, z + 0.393, 3.68, 0.26, 0.04)
    add(oak, x, 0.98, z, 3.92, 0.12, 0.91, 'round')
    for (const side of [-1, 1]) computer(x + 0.99 * side, z - 0.11, 1.04)
  }
  function shelves(x: number, accent: number) {
    add(white, x, 0.96, -4.07, 3.84, 1.92, 0.55)
    for (let i = 0; i < 3; i++) {
      const y = 0.45 + i * 0.49
      add(trim, x, y, -3.78, 3.78, 0.06, 0.56)
      for (let j = 0; j < 8; j++) {
        const color = [accent, ice, white, 0x8bceda, 0xffcc89][(i + j) % 5]!
        add(color, x - 1.54 + j * 0.44, y + 0.2, -3.74, 0.38, 0.33, 0.34, 'round')
      }
    }
  }
  function bed(x: number, z: number) {
    add(slate, x, 0.3, z, 0.85, 0.46, 1.75, 'round')
    add(white, x, 0.62, z, 1.12, 0.28, 2.3, 'round')
    add(0x8ed6de, x, 0.81, z + 0.38, 1.13, 0.15, 1.55, 'round')
    add(white, x, 0.89, z - 0.72, 0.86, 0.24, 0.48, 'round')
    add(trim, x, 0.74, z - 1.15, 1.18, 0.82, 0.09, 'round')
  }
  function scanner(x: number) {
    add(trim, x, 0.34, -3.28, 2.55, 0.64, 0.88, 'round')
    add(white, x, 1.18, -3.26, 2.24, 2.24, 2.24, 'ring')
    add(0x5bb4de, x, 1.18, -3.01, 1.76, 1.76, 1.2, 'ring')
    add(trim, x, 0.4, -2.12, 0.62, 0.78, 1.48)
    add(white, x, 0.8, -2.27, 0.83, 0.14, 1.85, 'round')
    add(ice, x, 0.9, -2.27, 0.77, 0.08, 1.8, 'round')
  }
  function clinic(x: number, accent: number) {
    bed(x + 1.37, -2.93)
    add(white, x - 1.07, 0.42, -2.61, 1.65, 0.8, 0.72)
    add(oak, x - 1.07, 0.86, -2.61, 1.78, 0.09, 0.79, 'round')
    computer(x - 1.34, -2.65, 0.91)
    seats(x - 1.15, -3.57, 1, accent)
    add(slate, x - 0.91, 0.21, -1.78, 0.12, 0.42, 0.12, 'cylinder')
    add(accent, x - 0.91, 0.47, -1.78, 0.52, 0.12, 0.52, 'cylinder')
    cross(x + 0.19, 1.49, -4.32, 0.72, accent)
  }
  function room(x: number, i: number) {
    const accent = [blue, 0x2b94bd, mint][i]!
    add([0xd2e7fc, 0xdaedfb, 0xcaf2e9][i]!, x, -0.002, -2.61, 4.93, 0.018, 3.91)
    // Back wall: accent band, inset clerestory and painted wall.
    add(0xe2eaf3, x, 1.2, -4.58, 5.04, 2.41, 0.25)
    add(white, x, 2.41, -4.58, 5.1, 0.09, 0.28)
    add(accent, x, 2.12, -4.44, 4.9, 0.21, 0.05)
    for (const side of [-1, 1]) {
      add(ice, x + side * 1.39, 1.32, -4.426, 1.58, 1.09, 0.06)
      add(white, x + side * 1.39, 1.32, -4.382, 0.075, 1.1, 0.05)
      add(white, x + side * 1.39, 0.77, -4.38, 1.68, 0.08, 0.18)
      // Open doorways with low partitions, unobstructed at every zoom level.
      const edge = x + side * 1.7
      add(white, edge, 0.42, -0.69, 1.5, 0.84, 0.19)
      add(0xa6d9ed, edge, 0.91, -0.69, 1.44, 0.17, 0.12)
      add(accent, edge, 0.68, -0.59, 1.5, 0.12, 0.04)
    }
    if (floor === 1 && i === 1) {
      for (const dx of [-1.26, 1.26]) {
        seats(x + dx, -3.16, 3)
        seats(x + dx, -1.93, 3)
      }
      cross(x, 1.38, -4.31, 0.8, blue)
    } else if (floor === 1 && i === 0) {
      counter(x, -2.27, accent)
      cross(x, 1.38, -4.31, 0.72, accent)
      for (const dx of [-1, 1]) seats(x + dx, -3.25, 1, slate)
    } else if ((floor === 1 && i === 2) || (floor === 2 && i === 1)) {
      shelves(x, accent)
      counter(x, -2.18, accent)
      cross(x, 0.59, -1.76, 0.54, white)
    } else if (floor === 2 && i === 0) {
      scanner(x)
    } else if (floor === 2) {
      bed(x + 1.15, -2.82)
      bed(x - 1.15, -2.82)
      cross(x, 1.38, -4.31, 0.72, mint)
    } else clinic(x, accent)
  }

  // Foundation, fine joints and windows along the outside edges.
  add(0x8097b3, 0, -0.44, 0, 15.52, 0.18, 9.37)
  add(white, 0, -0.26, 0, 15.76, 0.31, 9.61)
  add(0x86b6d5, 0, -0.107, 0, 15.73, 0.08, 9.59)
  add(0xeff4fa, 0, -0.046, 0, 15.8, 0.092, 9.65)
  for (let i = -6; i <= 6; i++) add(0xdce6f2, i * 1.13, 0.001, 2.04, 0.011, 0.002, 5.43)
  for (let i = 0; i < 5; i++) add(0xdce6f2, 0, 0.001, -0.27 + i * 1.1, 15.24, 0.002, 0.011)
  bays.forEach(room)
  for (const x of [-7.56, -2.5, 2.5, 7.56]) {
    add(white, x, 0.76, -2.62, 0.16, 1.52, 4.12)
    add(white, x, 1.17, -4.22, 0.2, 2.34, 0.72)
    add(trim, x, 0.14, -2.62, 0.19, 0.27, 4.12)
    add(white, x, 1.23, -0.77, 0.22, 0.58, 0.31)
  }
  for (const side of [-1, 1]) {
    const x = side * 7.62
    add(white, x, 0.38, 1.92, 0.22, 0.76, 5.55)
    add(ice, x, 0.86, 1.98, 0.16, 0.93, 5.35)
    add(white, x, 1.35, 1.98, 0.19, 0.09, 5.45)
    for (let i = 0; i < 5; i++) add(white, x, 0.67, -0.74 + i * 1.35, 0.23, 1.38, 0.09)
    add(white, side * 4.57, 0.27, 4.61, 6.22, 0.54, 0.22)
    add(ice, side * 4.57, 0.55, 4.61, 6.18, 0.22, 0.15)
    add(white, side * 4.57, 0.69, 4.61, 6.24, 0.07, 0.21)
    for (let i = 0; i < 5; i++) add(white, side * (1.55 + 1.5 * i), 0.37, 4.61, 0.1, 0.72, 0.24)
    plant(side * 7.01, -1.22, 1.05)
    plant(side * 7, 0.42)
  }

  // Central lift: the passenger doors face east, onto the clear centre aisle.
  add(0xabc1d8, -2.58, 0.78, 3.12, 2.08, 1.56, 1.38)
  add(white, -2.58, 1.55, 3.12, 2.15, 0.13, 1.48, 'round')
  add(slate, -1.525, 0.68, 3.12, 0.05, 1.36, 1.13)
  for (const z of [2.88, 3.36]) add(0xc4d6e5, -1.49, 0.63, z, 0.045, 1.26, 0.45)
  add(dark, -1.51, 1.43, 3.12, 0.09, 0.13, 0.43)
  add(white, -2.58, 0.78, 3.83, 2.04, 1.48, 0.06)
  add(blue, -2.58, 0.84, 3.9, 0.87, 0.82, 0.08, 'round')
  for (const sign of [-1, 1]) {
    const cx = -2.58 + sign * 0.17
    add(white, cx, 0.84, 3.95, 0.065, 0.54, 0.03)
    for (const s of [-1, 1])
      add(white, cx + s * 0.07, 0.84 + sign * 0.18, 3.95, 0.07, 0.23, 0.03, 'box', 0, 0, s * sign * 0.78)
  }

  // East escalator, sloping handrails and paired waiting benches.
  for (let i = 0; i < 10; i++) {
    const h = 0.104 * (i + 1)
    add(0x9cb4ca, stairs[0], h / 2, 1.74 + i * 0.24, 1.56, h, 0.24)
    add(0xd5e5f3, stairs[0], h + 0.02, 1.74 + i * 0.24, 1.56, 0.048, 0.25)
  }
  for (const sign of [-1, 1]) {
    const x = stairs[0] + sign * 0.82
    add(0x93cadd, x, 0.86, 2.84, 0.1, 0.56, 2.72, 'round', -0.41)
    add(slate, x, 1.2, 2.84, 0.13, 0.12, 2.9, 'round', -0.41)
  }
  for (const z of [2.03, 3.22]) {
    seats(-5.5, z, 4, 0x6fabe6)
    seats(2.67, z, 4, 0x5399dd)
  }
  plant(-7, 3.94, 1.3)
  plant(-3.98, 3.95, 1.04)
  plant(4.13, 3.86, 1.18)
  plant(1.15, 2.21, 0.96)

  if (floor === 1) {
    // Flush entry, steps and the parallel ramp on its west side.
    for (let i = 0; i < 4; i++) {
      add(white, 0.34, -0.07 - i * 0.09, 5.04 + i * 0.32, 1.89, 0.14, 0.33)
    }
    add(0xd1e5f1, -1.06, -0.21, 5.48, 0.88, 0.14, 1.41, 'box', 0.21)
    for (const side of [-1, 1]) {
      add(white, side * 1.43, 0.54, 4.77, 0.17, 1.08, 0.45)
      add(mint, side * 1.43, 1.1, 4.77, 0.19, 0.1, 0.45)
      if (side > 0) plant(1.7, 4.06, 1)
    }
  } else {
    add(ice, 0, 0.32, 4.61, 2.95, 0.64, 0.17)
    add(white, 0, 0.68, 4.61, 2.99, 0.08, 0.22)
  }

  const form = {
    box: () => new T.BoxGeometry(),
    round: () => new RoundedBoxGeometry(1, 1, 1, 1, 0.075),
    cylinder: () => new T.CylinderGeometry(0.5, 0.4, 1, 14),
    leaf: () => new T.SphereGeometry(0.5, 8, 6),
    ring: () => new T.TorusGeometry(0.39, 0.125, 12, 40),
  }
  const shell = new T.Group()
  const material = new T.MeshLambertMaterial()
  for (const [shape, parts] of batches) {
    const mesh = new T.InstancedMesh(form[shape](), material, parts.length)
    const tint = new T.Color()
    parts.forEach((part, i) => {
      mesh.setMatrixAt(i, part.matrix)
      mesh.setColorAt(i, tint.setHex(part.color))
    })
    mesh.receiveShadow = mesh.castShadow = true
    shell.add(mesh)
  }
  return shell
}

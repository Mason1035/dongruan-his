import * as T from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import type { RouteMode } from './wayfinding/wayfindingData'

export interface CampusOptions {
  rooms?: string[][]
  mode?: RouteMode
  reducedMotion?: boolean
}

const DEFAULT_ROOMS = [
  ['挂号收费', '候诊大厅', '门诊药房'],
  ['检查区', '检验区', '处置区'],
  ['呼吸内科', '消化内科', '心血管内科'],
  ['普外科', '儿科', '眼科'],
]

const FLOOR_HEIGHT = 2.0
const ROOM_X = [-3.85, 0, 3.85] as const
const ELEVATOR_POS = { x: 0, z: 2.55 }
const ESCALATOR_POS = { x: 4.85, z: 2.18 }
const CORRIDOR_Z = 0.25

/**
 * 东软云医疗 3.0 院内三维导览（Three.js 正交剖面）
 * - 保持旧版 4 参调用签名兼容：`campus(host, label, pick, onLost)`
 * - 新增可选第 5 参：`{ rooms, mode, reducedMotion }`
 * - 全部文字铭牌采用本地 CanvasTexture 生成，零外部资源依赖。
 */
export function campus(
  host: HTMLElement,
  label: HTMLElement,
  pick: (n: number) => void,
  onLost: () => void,
  options?: CampusOptions,
) {
  const roomLabels = options?.rooms?.length ? options.rooms : DEFAULT_ROOMS
  let routeMode: RouteMode = options?.mode ?? 'standard'
  let reducedMotion =
    options?.reducedMotion ?? matchMedia('(prefers-reduced-motion: reduce)').matches

  const scene = new T.Scene()
  const gl = new T.WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'low-power' })
  gl.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
  gl.shadowMap.enabled = true
  gl.shadowMap.type = T.PCFSoftShadowMap
  gl.domElement.style.touchAction = 'none'
  gl.domElement.setAttribute('aria-hidden', 'true')
  host.prepend(gl.domElement)

  const camera = new T.OrthographicCamera(-9, 9, 8, -8, 0.1, 140)
  const controls = new OrbitControls(camera, gl.domElement)
  controls.enableDamping = false
  controls.enablePan = false
  controls.enableZoom = true
  controls.minPolarAngle = 0.14
  controls.maxPolarAngle = 1.32
  controls.minZoom = 0.65
  controls.maxZoom = 2.4

  const sun = new T.DirectionalLight(0xfffdf5, 2.15)
  sun.position.set(7, 16, 9)
  sun.castShadow = true
  sun.shadow.mapSize.set(1536, 1536)
  Object.assign(sun.shadow.camera, { left: -13, right: 13, bottom: -13, top: 13, near: 0.4, far: 54 })
  sun.shadow.normalBias = 0.02
  sun.shadow.bias = -0.00015
  sun.shadow.radius = 4
  scene.add(sun, new T.HemisphereLight(0xeef8ff, 0xbedbe0, 1.9))

  const cube = new T.BoxGeometry()
  const round = new T.SphereGeometry(1, 14, 12)
  const ringGeo = new T.TorusGeometry(0.36, 0.06, 10, 32)
  const cylGeo = new T.CylinderGeometry(1, 1, 1, 16)
  const planeGeo = new T.PlaneGeometry(1, 1)

  const mats = new Map<string, T.MeshStandardMaterial>()
  const textures: T.Texture[] = []
  const extraMats: T.Material[] = []

  function stdMat(color: string, opts?: { opacity?: number; roughness?: number; metalness?: number }) {
    const key = `${color}|${opts?.opacity ?? 1}|${opts?.roughness ?? 0.82}|${opts?.metalness ?? 0}`
    let mat = mats.get(key)
    if (!mat) {
      mat = new T.MeshStandardMaterial({
        color,
        roughness: opts?.roughness ?? 0.82,
        metalness: opts?.metalness ?? 0,
        transparent: (opts?.opacity ?? 1) < 1,
        opacity: opts?.opacity ?? 1,
      })
      mats.set(key, mat)
    }
    return mat
  }

  function block(
    parent: T.Object3D,
    x: number,
    y: number,
    z: number,
    w: number,
    height: number,
    depth: number,
    color: string,
    geo: T.BufferGeometry = cube,
    matOpts?: { opacity?: number; roughness?: number; metalness?: number },
  ) {
    const box = new T.Mesh(geo, stdMat(color, matOpts))
    box.position.set(x, y, z)
    box.scale.set(w, height, depth)
    box.receiveShadow = (matOpts?.opacity ?? 1) >= 0.99
    box.castShadow = (matOpts?.opacity ?? 1) >= 0.99
    parent.add(box)
    return box
  }

  function signSprite(
    text: string,
    bgColor: string,
    fgColor = '#ffffff',
    width = 2.15,
    height = 0.5,
  ) {
    const canvas = document.createElement('canvas')
    canvas.width = 256
    canvas.height = 64
    const ctx = canvas.getContext('2d')
    if (ctx) {
      ctx.fillStyle = bgColor
      ctx.beginPath()
      ctx.roundRect(4, 4, 248, 56, 14)
      ctx.fill()
      ctx.fillStyle = fgColor
      ctx.font = 'bold 28px "PingFang SC", "Microsoft YaHei", system-ui, sans-serif'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(text, 128, 34, 230)
    }
    const tex = new T.CanvasTexture(canvas)
    tex.colorSpace = T.SRGBColorSpace
    textures.push(tex)
    const mat = new T.SpriteMaterial({ map: tex, transparent: true, depthTest: false })
    extraMats.push(mat)
    const sprite = new T.Sprite(mat)
    sprite.scale.set(width, height, 1)
    sprite.renderOrder = 6
    return sprite
  }

  const wall = '#eff7f7'
  const tile = '#c8e3e2'
  const aqua = '#0f8a78'
  const blue = '#1e5b78'
  const accBlue = '#2563eb'
  const floorAccents = ['#007d71', '#2563a8', '#0f766e', '#4a55a2']

  // Campus base plate & trees
  const base = new T.Group()
  scene.add(base)
  block(base, 0, -0.38, 0, 15.6, 0.54, 11.2, '#a7c8c8')
  block(base, 0, -0.12, 0, 15.75, 0.1, 11.35, '#ebf5f1')
  for (const side of [-1, 1]) {
    for (const x of [-7.05, 7.05]) {
      block(base, x, -0.02, side * 2.25, 1.0, 0.18, 4.3, '#84cbb0')
      for (let i = 0; i < 3; i++) {
        const z = side * (0.85 + i * 1.5)
        const s = i === 1 ? 0.84 : 1
        block(base, x, 0.48, z, 0.12, 0.96, 0.12, '#9e7554')
        block(
          base,
          x,
          1.22 * s,
          z,
          0.56 * s,
          0.9 * s,
          0.56 * s,
          i === 1 ? '#5baf86' : '#329882',
          round,
        )
      }
    }
  }

  // Accessible ramp on 1F south-west entrance
  const ramp = new T.Mesh(cube, stdMat('#93c5fd', { roughness: 0.7 }))
  ramp.position.set(-1.75, 0.1, 4.48)
  ramp.scale.set(1.45, 0.12, 1.25)
  ramp.rotation.z = 0.08
  base.add(ramp)
  const rampSign = signSprite('无障碍坡道', '#1d4ed8', '#ffffff', 1.65, 0.4)
  rampSign.position.set(-1.95, 0.9, 4.85)
  base.add(rampSign)

  const entrySign = signSprite('1F 门诊正门', '#007d71', '#ffffff', 1.85, 0.42)
  entrySign.position.set(0.35, 2.38, 4.65)
  base.add(entrySign)

  // Build 4 floors
  const floors: T.Group[] = []
  const surfaces: T.Mesh[][] = []
  const roomSignGroups: T.Sprite[][] = []

  for (let f = 0; f < 4; f++) {
    const g = new T.Group()
    floors.push(g)
    scene.add(g)
    g.position.y = f * FLOOR_HEIGHT
    const accent = floorAccents[f] ?? '#007d71'
    const panes: T.Mesh[] = []
    surfaces.push(panes)
    const signs: T.Sprite[] = []
    roomSignGroups.push(signs)

    // Slab + perimeter band colored by floor
    block(g, 0, 0, 0, 12.6, 0.24, 8.2, wall)
    block(g, 0, -0.02, 4.12, 12.62, 0.14, 0.08, accent)
    block(g, -6.32, -0.02, 0, 0.08, 0.14, 8.22, accent)
    block(g, 6.32, -0.02, 0, 0.08, 0.14, 8.22, accent)
    block(g, 0, 0.14, 0, 12.2, 0.06, 7.85, '#e5efef')
    // Public corridor strip
    block(g, 0, 0.165, CORRIDOR_Z, 11.9, 0.04, 1.45, tile)

    // Floor badge on west edge
    const fBadge = signSprite(`${f + 1}F`, accent, '#ffffff', 0.9, 0.45)
    fBadge.position.set(-6.05, 1.25, 3.6)
    g.add(fBadge)

    // Rear wall
    block(g, 0, 1.0, -3.9, 12.2, 1.85, 0.16, wall)

    // Side walls (glass curtain hints)
    for (const s of [-1, 1]) {
      block(g, s * 6.08, 0.85, 0, 0.18, 1.5, 7.85, wall)
      for (let j = 0; j < 4; j++) {
        block(g, s * 6.18, 0.94, (j - 1.5) * 1.65, 0.05, 0.96, 1.32, '#7ab8c9', cube, {
          opacity: 0.45,
          roughness: 0.2,
        })
      }
      // Low south parapet so interior stays visible
      block(g, s * 3.55, 0.42, 3.92, 4.9, 0.6, 0.1, '#a9d0d4', cube, { opacity: 0.55 })
    }

    // 3 room zones per floor
    for (let i = 0; i < 3; i++) {
      const x = ROOM_X[i] ?? 0
      const rName = roomLabels[f]?.[i] ?? `${f + 1}F-${i + 1}`
      const startIdx = g.children.length

      // Floor highlight tile
      const pane = block(g, x, 0.185, -2.18, 3.74, 0.055, 2.98, '#dff1ed')
      panes.push(pane)

      // Dividers & front partition wall with door opening
      if (i < 2) block(g, x + 1.94, 0.94, -2.24, 0.12, 1.58, 3.22, wall)
      block(g, x - 0.62, 0.88, -0.72, 2.48, 1.48, 0.12, wall)
      // Accent lintel bar
      block(g, x - 0.62, 1.42, -0.62, 1.7, 0.24, 0.08, accent)

      // Distinct furniture per floor & zone
      if (f === 0) {
        if (i === 0) {
          // 挂号收费：双工位收费柜台 + 显示屏
          block(g, x - 0.55, 0.56, -1.25, 2.4, 0.84, 0.44, '#0e7490')
          block(g, x - 0.55, 1.02, -1.25, 2.5, 0.08, 0.54, '#ffffff')
          block(g, x - 1.1, 1.24, -1.25, 0.52, 0.34, 0.06, blue)
          block(g, x + 0.05, 1.24, -1.25, 0.52, 0.34, 0.06, blue)
        } else if (i === 1) {
          // 候诊大厅：弧形/岛式导诊台 + 绿植
          block(g, x - 0.3, 0.5, -2.0, 2.1, 0.72, 0.7, '#0f8a78')
          block(g, x - 0.3, 0.9, -2.0, 2.22, 0.09, 0.82, '#ffffff')
          block(g, x + 1.2, 0.45, -2.9, 0.36, 0.56, 0.36, '#94a3b8', cylGeo)
          block(g, x + 1.2, 0.95, -2.9, 0.46, 0.56, 0.46, '#34a889', round)
        } else {
          // 门诊药房：取药窗口 + 绿十字标识 + 药架
          block(g, x - 0.5, 0.58, -1.22, 2.35, 0.86, 0.42, '#0f8a61')
          block(g, x - 0.5, 1.04, -1.22, 2.45, 0.08, 0.52, '#ffffff')
          block(g, x - 0.5, 1.48, -0.57, 0.34, 0.1, 0.05, '#22c55e')
          block(g, x - 0.5, 1.48, -0.57, 0.1, 0.34, 0.05, '#22c55e')
          for (let shelf = 0; shelf < 3; shelf++) {
            block(g, x + 1.32, 0.42 + shelf * 0.45, -2.86, 0.76, 0.06, 1.5, wall)
            for (let j = 0; j < 4; j++) {
              block(
                g,
                x + 1.32,
                0.59 + shelf * 0.45,
                -3.36 + j * 0.34,
                0.6,
                0.26,
                0.22,
                (shelf + j) % 2 === 0 ? '#7ed3b8' : '#fde68a',
              )
            }
          }
        }
      } else if (f === 1) {
        if (i === 0) {
          // 检查区：CT/影像圆环机架 + 检查床
          block(g, x - 0.35, 0.88, -2.65, 1.45, 1.28, 0.62, '#d8e6f3')
          const gantry = new T.Mesh(new T.TorusGeometry(0.42, 0.14, 12, 28), stdMat('#2563eb'))
          gantry.position.set(x - 0.35, 0.88, -2.3)
          g.add(gantry)
          block(g, x - 0.35, 0.48, -1.85, 0.68, 0.16, 1.55, '#64748b')
        } else if (i === 1) {
          // 检验区：实验台 + 分析仪 + 采血窗
          block(g, x - 0.2, 0.52, -2.7, 2.35, 0.7, 0.85, '#cce7ef')
          block(g, x - 0.2, 0.9, -2.7, 2.45, 0.08, 0.95, '#ffffff')
          block(g, x - 0.75, 1.2, -2.75, 0.8, 0.52, 0.58, '#0891b2')
          block(g, x + 0.55, 1.15, -2.75, 0.65, 0.42, 0.5, '#1e5b78')
          block(g, x - 0.5, 0.58, -1.22, 1.9, 0.8, 0.38, '#0284c7')
        } else {
          // 处置区：处置床 + 输液架
          block(g, x - 0.4, 0.48, -2.35, 1.75, 0.55, 0.82, '#fed7aa')
          block(g, x - 0.4, 0.8, -2.35, 1.85, 0.1, 0.9, '#ffffff')
          block(g, x + 0.95, 1.05, -2.35, 0.06, 1.75, 0.06, '#64748b')
          block(g, x + 0.95, 1.85, -2.35, 0.45, 0.06, 0.06, '#c2410c')
        }
      } else {
        // 3F / 4F 门诊诊室：诊桌、电脑、诊椅、检查床
        block(g, x - 0.42, 0.54, -2.1, 1.75, 0.7, 0.68, '#f5e1c1')
        block(g, x - 0.42, 0.92, -2.1, 1.92, 0.1, 0.78, '#ffffff')
        block(g, x - 0.72, 1.14, -2.02, 0.52, 0.35, 0.08, blue)
        block(g, x - 0.18, 0.56, -2.98, 0.56, 0.64, 0.62, accent)
        block(g, x + 1.28, 0.52, -2.86, 0.64, 0.7, 1.32, '#9bd0ca')
        block(g, x + 1.28, 0.94, -2.86, 0.72, 0.16, 1.38, '#ffffff')
      }

      // Room signage sprite
      const sprite = signSprite(rName, accent, '#ffffff', 2.0, 0.46)
      sprite.position.set(x, 2.05, -1.55)
      g.add(sprite)
      signs.push(sprite)

      // Tag interactive meshes on this floor for raycast picking
      for (const part of g.children.slice(startIdx)) {
        part.userData.room = i
        part.userData.floor = f + 1
      }
    }

    // Waiting benches along south side
    for (let k = 0; k < 3; k++) {
      const bx = -4.2 + k * 0.9
      block(g, bx, 0.42, 2.25, 0.68, 0.32, 0.54, '#79b3c0')
      block(g, bx, 0.65, 2.48, 0.68, 0.46, 0.11, blue)
    }
    for (let k = 0; k < 2; k++) {
      const bx = 1.9 + k * 0.9
      block(g, bx, 0.42, 2.25, 0.68, 0.32, 0.54, '#79b3c0')
      block(g, bx, 0.65, 2.48, 0.68, 0.46, 0.11, blue)
    }

    // Central accessible elevator cabin (blue glass shaft)
    block(g, ELEVATOR_POS.x, 0.92, ELEVATOR_POS.z, 1.32, 1.55, 1.15, '#93c5fd', cube, {
      opacity: 0.38,
      roughness: 0.15,
    })
    block(g, ELEVATOR_POS.x, 0.2, ELEVATOR_POS.z, 1.38, 0.08, 1.22, '#1d4ed8')
    // East escalator/stair core
    for (let s = 0; s < 4; s++) {
      block(
        g,
        ESCALATOR_POS.x,
        0.25 + s * 0.22,
        ESCALATOR_POS.z + 0.55 - s * 0.38,
        1.1,
        0.12,
        0.34,
        '#0f766e',
      )
    }
    block(g, ESCALATOR_POS.x, 0.2, ESCALATOR_POS.z, 1.24, 0.06, 1.68, '#99f6e4', cube, { opacity: 0.5 })

    if (f === 0) {
      // Main entrance vestibule canopy
      block(g, 0, 0.35, 4.18, 2.55, 0.14, 1.05, '#c1dfdd')
      block(g, 0, 0.18, 4.55, 3.0, 0.16, 1.1, '#e6f4ef')
      block(g, 0, 1.92, 4.22, 2.95, 0.18, 1.22, '#0f8a78')
      const elevLabel = signSprite('无障碍直梯', '#1d4ed8', '#ffffff', 1.55, 0.36)
      elevLabel.position.set(ELEVATOR_POS.x, 1.65, ELEVATOR_POS.z + 0.8)
      g.add(elevLabel)
      const escLabel = signSprite('东侧扶梯', '#0f766e', '#ffffff', 1.35, 0.36)
      escLabel.position.set(ESCALATOR_POS.x, 1.65, ESCALATOR_POS.z + 0.8)
      g.add(escLabel)
    }
  }

  // Destination marker + dynamic segmented route group
  const marker = new T.Group()
  scene.add(marker)
  const dot = block(marker, 0, 0.42, 0, 0.24, 0.24, 0.24, '#f59e0b', round)
  const ringMat = new T.MeshBasicMaterial({ color: 0xf59e0b })
  extraMats.push(ringMat)
  const ring = new T.Mesh(ringGeo, ringMat)
  ring.rotation.x = -Math.PI / 2
  ring.position.y = 0.08
  marker.add(ring)

  const routeGroup = new T.Group()
  scene.add(routeGroup)

  function drawLineSegment(
    x1: number,
    y1: number,
    z1: number,
    x2: number,
    y2: number,
    z2: number,
    color: string,
    thickness = 0.16,
  ) {
    const start = new T.Vector3(x1, y1, z1)
    const end = new T.Vector3(x2, y2, z2)
    const dist = start.distanceTo(end)
    if (dist < 0.02) return
    const mesh = new T.Mesh(cube, stdMat(color, { roughness: 0.35 }))
    const mid = start.clone().add(end).multiplyScalar(0.5)
    mesh.position.copy(mid)
    const dx = Math.abs(x2 - x1)
    const dy = Math.abs(y2 - y1)
    const dz = Math.abs(z2 - z1)
    if (dy >= dx && dy >= dz) {
      mesh.scale.set(thickness, dist, thickness)
    } else if (dx >= dz) {
      mesh.scale.set(dist, thickness * 0.45, thickness)
    } else {
      mesh.scale.set(thickness, thickness * 0.45, dist)
    }
    mesh.renderOrder = 3
    routeGroup.add(mesh)
  }

  function rebuildRoute(targetFloor: number, targetSlot: number) {
    routeGroup.clear()
    const accessible = routeMode === 'accessible'
    const color = accessible ? '#1d4ed8' : '#007d71'
    const doorX = (ROOM_X[targetSlot] ?? 0) + 1.22
    const doorZ = -0.68
    const y0 = 0.28
    const yTarget = (targetFloor - 1) * FLOOR_HEIGHT + 0.28

    // Segment 1: 1F entrance / ramp -> 1F corridor
    const entryX = accessible ? -1.75 : 0
    const entryZ = 4.42
    drawLineSegment(entryX, y0, entryZ, entryX, y0, 3.05, color)
    drawLineSegment(entryX, y0, 3.05, accessible ? ELEVATOR_POS.x : entryX, y0, 3.05, color)

    if (targetFloor === 1) {
      const midX = accessible ? ELEVATOR_POS.x : entryX
      drawLineSegment(midX, y0, 3.05, midX, y0, CORRIDOR_Z, color)
      drawLineSegment(midX, y0, CORRIDOR_Z, doorX, y0, CORRIDOR_Z, color)
      drawLineSegment(doorX, y0, CORRIDOR_Z, doorX, y0, doorZ, color)
      return
    }

    // Multi-floor path: 1F -> vertical shaft -> target floor corridor -> target door
    const core = accessible ? ELEVATOR_POS : ESCALATOR_POS
    if (accessible) {
      drawLineSegment(ELEVATOR_POS.x, y0, 3.05, ELEVATOR_POS.x, y0, ELEVATOR_POS.z, color)
    } else {
      drawLineSegment(entryX, y0, 3.05, entryX, y0, CORRIDOR_Z, color)
      drawLineSegment(entryX, y0, CORRIDOR_Z, ESCALATOR_POS.x, y0, CORRIDOR_Z, color)
      drawLineSegment(ESCALATOR_POS.x, y0, CORRIDOR_Z, ESCALATOR_POS.x, y0, ESCALATOR_POS.z, color)
    }

    // Vertical shaft beam + floor waypoint beads
    drawLineSegment(core.x, y0, core.z, core.x, yTarget, core.z, color, 0.22)
    for (let fl = 1; fl <= targetFloor; fl++) {
      block(routeGroup, core.x, (fl - 1) * FLOOR_HEIGHT + 0.36, core.z, 0.34, 0.34, 0.34, color, round)
    }

    // Target floor corridor walk
    drawLineSegment(core.x, yTarget, core.z, core.x, yTarget, CORRIDOR_Z, color)
    drawLineSegment(core.x, yTarget, CORRIDOR_Z, doorX, yTarget, CORRIDOR_Z, color)
    drawLineSegment(doorX, yTarget, CORRIDOR_Z, doorX, yTarget, doorZ, color)

    // Pin arrow plane above destination door
    const glow = new T.Mesh(
      planeGeo,
      stdMat(color, { opacity: 0.22, roughness: 0.6 }),
    )
    extraMats.push(glow.material)
    glow.rotation.x = -Math.PI / 2
    glow.position.set(doorX, yTarget - 0.04, doorZ - 0.45)
    glow.scale.set(1.25, 1.0, 1)
    routeGroup.add(glow)

    // Update marker color to match accessibility cue
    dot.material = stdMat(accessible ? '#1d4ed8' : '#f59e0b', { roughness: 0.35 })
    ringMat.color.set(accessible ? 0x2563eb : 0xf59e0b)
  }

  const labelPosition = new T.Vector3()
  const raycaster = new T.Raycaster()
  const pointer = new T.Vector2()
  let anchor: T.Vector2 | undefined

  let frame = 0
  let targetIndex = 0
  let viewIndex = 0
  let slot = 0

  function press(e: PointerEvent) {
    if (e.isPrimary && e.button === 0) anchor = new T.Vector2(e.clientX, e.clientY)
  }

  function tap(e: PointerEvent) {
    if (!e.isPrimary || !anchor) return
    const first = anchor
    anchor = undefined
    if (first.distanceTo(pointer.set(e.clientX, e.clientY)) > 6) return
    const bounds = gl.domElement.getBoundingClientRect()
    pointer.set(
      (2 * (e.clientX - bounds.left)) / bounds.width - 1,
      1 - (2 * (e.clientY - bounds.top)) / bounds.height,
    )
    raycaster.setFromCamera(pointer, camera)
    const activeGroup = floors[viewIndex]
    if (!activeGroup) return
    const hit = raycaster
      .intersectObjects(activeGroup.children, false)
      .find((v) => v.object.userData.room != null)
    if (hit) pick(Number(hit.object.userData.room))
  }

  gl.domElement.addEventListener('pointerdown', press)
  gl.domElement.addEventListener('pointerup', tap)
  gl.domElement.addEventListener('webglcontextlost', onLost)

  function render() {
    gl.render(scene, camera)
    labelPosition.copy(marker.position)
    labelPosition.y += 1.08
    labelPosition.project(camera)
    label.style.left = Math.min(84, Math.max(16, (labelPosition.x + 1) * 50)) + '%'
    label.style.top = Math.min(88, Math.max(14, (1 - labelPosition.y) * 50)) + '%'
  }

  function resize() {
    const w = host.clientWidth
    const h = host.clientHeight
    if (!w || !h) return
    const v = Math.max(15.2 + Math.max(targetIndex, viewIndex) * 0.72, (20.8 * h) / w)
    camera.top = v / 2
    camera.bottom = -v / 2
    camera.left = (-v * w) / (2 * h)
    camera.right = (v * w) / (2 * h)
    camera.updateProjectionMatrix()
    gl.setSize(w, h)
    render()
  }

  function reset() {
    camera.position.set(8.8, 17.5, 20.5)
    controls.target.set(0, 1.0 + Math.max(targetIndex, viewIndex) * 1.0, 0)
    camera.zoom = 1
    camera.updateProjectionMatrix()
    controls.update()
    render()
  }

  function updateVisuals(animateFloors: boolean) {
    resize()
    cancelAnimationFrame(frame)
    const start = performance.now()
    const initial = floors.map((g) => g.position.y)
    const targetYs = floors.map((_, i) => i * FLOOR_HEIGHT)

    surfaces.forEach((row, i) =>
      row.forEach((s, j) => {
        const isDest = i === targetIndex && j === slot
        const col = isDest ? (routeMode === 'accessible' ? accBlue : aqua) : '#dff1ed'
        s.material = stdMat(col, { roughness: isDest ? 0.55 : 0.85 })
      }),
    )

    const topShown = Math.max(targetIndex, viewIndex)
    floors.forEach((g, i) => {
      if (!g.visible && i <= topShown) initial[i] = (targetYs[i] ?? 0) + 1.35
      g.visible = i <= topShown
      const signs = roomSignGroups[i]
      if (signs) signs.forEach((sp) => (sp.visible = i === viewIndex))
    })

    rebuildRoute(targetIndex + 1, slot)
    const doorX = (ROOM_X[slot] ?? 0) + 1.22

    function step() {
      const t = animateFloors && !reducedMotion ? Math.min(1, (performance.now() - start) / 420) : 1
      const k = 1 - (1 - t) ** 3
      floors.forEach((g, i) => {
        const startY = initial[i] ?? 0
        const endY = targetYs[i] ?? 0
        g.position.y = startY + (endY - startY) * k
      })
      const targetFloorY = floors[targetIndex]?.position.y ?? 0
      marker.position.set(doorX, targetFloorY + 0.25, -1.28)
      dot.position.y = reducedMotion ? 0.42 : 0.42 + Math.sin(t * Math.PI) * 0.26
      controls.target.y = 1.0 + topShown * 1.02
      controls.update()
      render()
      if (t < 1) frame = requestAnimationFrame(step)
    }
    step()
  }

  function set(f: number, n: number) {
    targetIndex = Math.max(0, Math.min(3, f - 1))
    viewIndex = targetIndex
    slot = Math.max(0, Math.min(2, n))
    updateVisuals(true)
  }

  function previewFloor(f: number) {
    viewIndex = Math.max(0, Math.min(3, f - 1))
    updateVisuals(false)
  }

  function setMode(next: RouteMode) {
    routeMode = next
    updateVisuals(false)
  }

  function setReducedMotion(next: boolean) {
    reducedMotion = next
    if (next) {
      cancelAnimationFrame(frame)
      dot.position.y = 0.42
      render()
    }
  }

  function rotate(direction: number) {
    camera.position
      .sub(controls.target)
      .applyAxisAngle(new T.Vector3(0, 1, 0), (direction * Math.PI) / 6)
      .add(controls.target)
    controls.update()
  }

  function tilt(direction: number) {
    const offset = camera.position.clone().sub(controls.target)
    const sph = new T.Spherical().setFromVector3(offset)
    sph.phi = T.MathUtils.clamp(sph.phi + direction * 0.16, controls.minPolarAngle, controls.maxPolarAngle)
    offset.setFromSpherical(sph)
    camera.position.copy(controls.target).add(offset)
    controls.update()
  }

  function zoom(factor: number) {
    camera.zoom = T.MathUtils.clamp(camera.zoom * factor, controls.minZoom, controls.maxZoom)
    camera.updateProjectionMatrix()
    render()
  }

  controls.addEventListener('change', render)
  const watcher = new ResizeObserver(resize)
  watcher.observe(host)

  reset()
  resize()

  return {
    rotate,
    tilt,
    set,
    previewFloor,
    setMode,
    setReducedMotion,
    zoom,
    reset: () => {
      viewIndex = targetIndex
      reset()
      updateVisuals(false)
    },
    dispose() {
      gl.domElement.removeEventListener('pointerdown', press)
      gl.domElement.removeEventListener('pointerup', tap)
      gl.domElement.removeEventListener('webglcontextlost', onLost)
      watcher.disconnect()
      cancelAnimationFrame(frame)
      controls.dispose()
      cube.dispose()
      round.dispose()
      ringGeo.dispose()
      cylGeo.dispose()
      planeGeo.dispose()
      textures.forEach((tex) => tex.dispose())
      extraMats.forEach((mat) => mat.dispose())
      mats.forEach((m) => m.dispose())
      gl.dispose()
      gl.domElement.remove()
    },
  }
}

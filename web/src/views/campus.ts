import * as T from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import { placeLabels } from './wayfinding/labels'
import { buildFloor } from './wayfinding/floorModel'
import { bays, routePoints, type MapView, type Point } from './wayfinding/wayfindingData'

function decal(w: number, h: number, density: number) {
  const canvas = document.createElement('canvas')
  canvas.width = w * density
  canvas.height = h * density
  const pen = canvas.getContext('2d')!
  pen.translate(canvas.width / 2, canvas.height / 2)
  pen.scale(density, density)
  const map = new T.CanvasTexture(canvas)
  map.colorSpace = T.SRGBColorSpace
  const material = new T.MeshBasicMaterial({ map, transparent: true, depthWrite: false })
  const mesh = new T.Mesh(new T.PlaneGeometry(w, h), material)
  mesh.rotation.x = -Math.PI / 2
  return { mesh, pen, map }
}

function groundShadow() {
  const shadow = decal(23, 17, 32)
  shadow.mesh.position.set(0.1, -0.59, 0.12)
  const { pen } = shadow
  pen.shadowColor = 'rgba(34,65,106,.32)'
  pen.fillStyle = '#b0c0d3'
  for (const blur of [36, 9]) {
    pen.shadowBlur = blur
    pen.fillRect(-7.58, -4.54, 15.16, 9.08)
  }
  return shadow.mesh
}

// Paint in plan coordinates so the path lies on the floor, stays beneath
// objects, and has the same corners, endpoints and direction as the SVG plan.
function markRoute(layer: ReturnType<typeof decal>, points: Point[], compact: boolean) {
  const { pen, mesh, map } = layer
  mesh.visible = points.length > 0
  if (!mesh.visible) return
  const scale = compact ? 1.35 : 1
  const line = '#175bed'
  pen.clearRect(-8, -6, 16, 12)
  pen.lineJoin = pen.lineCap = 'round'
  pen.beginPath()
  for (const [x, z] of points) pen.lineTo(x, z)
  pen.strokeStyle = 'white'
  pen.lineWidth = 0.33 * scale
  pen.stroke()
  pen.strokeStyle = line
  pen.lineWidth = 0.2 * scale
  pen.stroke()
  for (let i = 1; i < points.length; i++) {
    const [x, z] = points[i - 1]!
    const [u, v] = points[i]!
    const d = Math.hypot(x - u, z - v)
    if (d < 1.85) continue
    pen.save()
    pen.translate(x, z)
    pen.rotate(Math.atan2(v - z, u - x))
    pen.strokeStyle = 'white'
    pen.lineWidth = 0.045 * scale
    const count = Math.max(1, Math.floor(d / 1.7))
    for (let k = 1; k <= count; k++) {
      const a = (d * k) / (count + 1)
      pen.beginPath()
      pen.moveTo(a - 0.046 * scale, -0.058 * scale)
      pen.lineTo(a + 0.033 * scale, 0)
      pen.lineTo(a - 0.046 * scale, 0.058 * scale)
      pen.stroke()
    }
    pen.restore()
  }
  function dot([x, z]: Point, r: number, color: string) {
    pen.fillStyle = color
    pen.beginPath()
    pen.arc(x, z, r * scale, 0, Math.PI * 2)
    pen.fill()
  }
  const from = points[0]!,
    to = points[points.length - 1]!
  dot(from, 0.29, 'white')
  dot(from, 0.212, '#009580')
  dot(from, 0.085, 'white')
  dot(to, 0.53, 'rgba(32,101,255,0.19)')
  dot(to, 0.33, 'white')
  dot(to, 0.25, line)
  dot(to, 0.105, 'white')
  map.needsUpdate = true
}

function release(object: T.Object3D) {
  const materials = new Set<T.Material>()
  object.traverse((node) => {
    if (node instanceof T.InstancedMesh) node.dispose()
    if (!(node instanceof T.Mesh)) return
    node.geometry.dispose()
    materials.add(node.material)
  })
  for (const mat of materials) {
    if (mat instanceof T.MeshBasicMaterial) mat.map?.dispose()
    mat.dispose()
  }
}

export function campus(host: HTMLElement, select: (slot: number) => void, onLost: () => void) {
  const canvas = document.createElement('canvas')
  const context = canvas.getContext('webgl2', { antialias: true, alpha: true })
  if (!context) throw new Error('WebGL 2 unavailable')
  const gl = new T.WebGLRenderer({ canvas, context, alpha: true, antialias: true })
  gl.shadowMap.enabled = true
  gl.shadowMap.type = T.PCFSoftShadowMap
  gl.shadowMap.autoUpdate = false
  canvas.setAttribute('aria-hidden', 'true')
  host.prepend(canvas)

  const world = new T.Scene()
  const camera = new T.OrthographicCamera(-10, 10, 10, -10, 0.1, 100)
  const light = new T.DirectionalLight(0xfffaf4, 1.54)
  light.position.set(-5, 12, 7)
  light.castShadow = true
  light.shadow.mapSize.set(1536, 1536)
  Object.assign(light.shadow.camera, { left: -10, right: 10, top: 10, bottom: -10, near: 0.1, far: 35 })
  light.shadow.camera.updateProjectionMatrix()
  light.shadow.normalBias = 0.025
  light.shadow.bias = -0.0002
  const fill = new T.DirectionalLight(0xe4f3ff, 0.48)
  fill.position.set(6, 3, -2)
  const paint = decal(16, 12, 96)
  paint.mesh.position.y = 0.025
  world.add(light, fill, new T.HemisphereLight(0xf8fbff, 0xd0e1fc, 1.8), groundShadow(), paint.mesh)

  const orbit = new OrbitControls(camera, canvas)
  orbit.enableDamping = false
  orbit.enablePan = false
  // A vertical swipe starting on the model can still scroll the patient page.
  canvas.style.touchAction = 'pan-y'
  orbit.minPolarAngle = 0.22
  orbit.maxPolarAngle = 1.12
  orbit.minZoom = 0.7
  orbit.maxZoom = 2.25
  orbit.zoomSpeed = 0.78
  const angle = 0.32
  orbit.target.set(0, 0.72, 0.12)
  camera.position.setFromSphericalCoords(30, 0.76, angle).add(orbit.target)
  orbit.update()
  orbit.saveState()

  let floorModel: T.Group | undefined
  let view: MapView | undefined
  let width = 0,
    height = 0,
    frame = 0
  let disposed = false,
    paused = false
  const anchors = [
    ...bays.map((x) => new T.Vector3(x, 2.44, -3.55)),
    new T.Vector3(0, -0.3, 5.85),
    new T.Vector3(-2.9, 0, 4.38),
    new T.Vector3(5.62, 0, 4.43),
  ]
  const labels = anchors.map((_, id) => host.querySelector<HTMLElement>(`[data-anchor="${id}"]`)!)
  const screen = new T.Vector3()

  function draw() {
    frame = 0
    if (disposed || paused || !width || !height || !view) return
    // Keep the plate legible across wide, square and portrait workspaces.
    const azimuth = orbit.getAzimuthalAngle()
    const x = Math.abs(Math.cos(azimuth)),
      z = Math.abs(Math.sin(azimuth))
    const polar = orbit.getPolarAngle()
    const spanX = 15.8 * x + 9.65 * z
    const spanY = (15.8 * z + 9.65 * x) * Math.cos(polar) + 3 * Math.sin(polar)
    const margin = width < 480 ? 8 : 18
    const unit = Math.min((width - 2 * margin) / spanX, (height - 2 * margin - 24) / spanY)
    if (unit <= 0) return
    camera.right = width / (2 * unit)
    camera.left = -camera.right
    camera.top = height / (2 * unit)
    camera.bottom = -camera.top
    camera.updateProjectionMatrix()
    gl.render(world, camera)
    const north = Math.atan2(Math.sin(azimuth), Math.cos(azimuth) * Math.cos(polar))
    host.style.setProperty('--north', `${north}rad`)
    const current = view
    const marks = labels.map((el, id) => {
      const anchor = anchors[id]!
      if (id === 3) anchor.x = current.mode === 'accessible' ? -1.04 : 0
      screen.copy(anchor).project(camera)
      const transfer = id === (current.mode === 'accessible' ? 4 : 5) && current.targetFloor > 1
      return {
        id,
        x: ((screen.x + 1) * width) / 2,
        y: ((1 - screen.y) * height) / 2,
        w: el.offsetWidth,
        h: el.offsetHeight,
        priority: id === 3 ? 2 : transfer ? 1 : 0,
      }
    })
    const layout = placeLabels(marks, width, height)
    for (const { id, x } of marks) {
      const el = labels[id]!
      const rect = layout.get(id)
      el.style.visibility = rect ? '' : 'hidden'
      if (!rect) continue
      el.style.left = `${rect.x}px`
      el.style.top = `${rect.y}px`
      if (id < 3) el.style.setProperty('--tip', `${Math.round(x - rect.x)}px`)
    }
  }
  function requestFrame() {
    if (!frame && !disposed && !paused) frame = requestAnimationFrame(draw)
  }
  function resize() {
    const w = host.clientWidth,
      h = host.clientHeight
    if (disposed || paused || !w || !h) return
    const compactChange = width < 480 !== w < 480
    width = w
    height = h
    gl.setPixelRatio(Math.min(2, Math.max(window.devicePixelRatio || 1, width < 1100 ? 1.5 : 1)))
    gl.setSize(width, height, false)
    if (compactChange && view) markRoute(paint, routePoints(view), width < 480)
    requestFrame()
  }
  function show(next: MapView) {
    if (disposed) return
    if (view?.floor !== next.floor) {
      if (floorModel) {
        world.remove(floorModel)
        release(floorModel)
      }
      floorModel = buildFloor(next.floor)
      world.add(floorModel)
      gl.shadowMap.needsUpdate = true
    }
    view = next
    markRoute(paint, routePoints(view), width < 480)
    requestFrame()
  }

  const plane = new T.Plane(new T.Vector3(0, 1, 0), -0.65)
  const ray = new T.Raycaster()
  let down: PointerEvent | undefined
  function start(e: PointerEvent) {
    down = e.isPrimary && e.button === 0 ? e : undefined
  }
  function finish(e: PointerEvent) {
    const first = down
    down = undefined
    if (
      !first ||
      e.pointerId !== first.pointerId ||
      Math.hypot(first.clientX - e.clientX, first.clientY - e.clientY) > 5
    )
      return
    const rect = canvas.getBoundingClientRect()
    ray.setFromCamera(
      new T.Vector2(
        ((e.clientX - rect.left) / rect.width) * 2 - 1,
        1 - ((e.clientY - rect.top) / rect.height) * 2,
      ),
      camera,
    )
    const hit = ray.ray.intersectPlane(plane, new T.Vector3())
    if (!hit || hit.z < -4.85 || hit.z > -0.57) return
    const slot = bays.findIndex((x) => Math.abs(x - hit.x) <= 2.45)
    if (slot !== -1) select(slot)
  }
  function shift(yaw: number, pitch: number) {
    camera.position
      .setFromSphericalCoords(30, orbit.getPolarAngle() + pitch, orbit.getAzimuthalAngle() + yaw)
      .add(orbit.target)
    orbit.update()
  }
  function lost() {
    if (!disposed) onLost()
  }
  canvas.addEventListener('pointerdown', start)
  canvas.addEventListener('pointerup', finish)
  canvas.addEventListener('webglcontextlost', lost)
  orbit.addEventListener('change', requestFrame)
  const observer = new ResizeObserver((entries) => {
    if (entries.some((entry) => entry.target === host)) resize()
    else requestFrame()
  })
  labels.forEach((el) => observer.observe(el))
  observer.observe(host)
  resize()
  return {
    show,
    rotate: (direction: number) => shift((direction * Math.PI) / 8, 0),
    tilt: (direction: number) => shift(0, direction * 0.15),
    zoom(factor: number) {
      camera.zoom = T.MathUtils.clamp(camera.zoom * factor, orbit.minZoom, orbit.maxZoom)
      requestFrame()
    },
    reset() {
      orbit.reset()
      requestFrame()
    },
    pause(hidden: boolean) {
      paused = hidden
      orbit.enabled = !hidden
      if (!paused) resize()
    },
    dispose() {
      if (disposed) return
      disposed = true
      observer.disconnect()
      cancelAnimationFrame(frame)
      orbit.removeEventListener('change', requestFrame)
      orbit.dispose()
      canvas.removeEventListener('pointerdown', start)
      canvas.removeEventListener('pointerup', finish)
      canvas.removeEventListener('webglcontextlost', lost)
      release(world)
      light.shadow.dispose()
      gl.dispose()
      canvas.remove()
    },
  }
}

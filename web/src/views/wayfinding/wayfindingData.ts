import type { Doctor, ServiceItem } from '../../types'

export type RouteMode = 'standard' | 'accessible'
export interface MapView {
  floor: number
  targetFloor: number
  slot: number
  mode: RouteMode
}
export interface RouteSegment {
  floor: number
  title: string
  detail: string
}

export const floors = [
  { name: '门诊服务', rooms: ['挂号收费', '候诊大厅', '门诊药房'], icons: ['WalletCards', 'UsersRound', 'Pill'] },
  { name: '医技中心', rooms: ['检查区', '检验区', '处置区'], icons: ['ScanHeart', 'FlaskConical', 'Syringe'] },
  {
    name: '内科诊室',
    rooms: ['呼吸内科', '消化内科', '心血管内科'],
    icons: ['Stethoscope', 'Stethoscope', 'HeartPulse'],
  },
  { name: '专科诊室', rooms: ['普外科', '儿科', '眼科'], icons: ['Stethoscope', 'Stethoscope', 'Stethoscope'] },
]
export const places = floors.flatMap((f, i) =>
  f.rooms.map((name, slot) => ({ floor: i + 1, slot, name, icon: f.icons[slot]! })),
)
export type Place = (typeof places)[number]
export const lobby = places[1]!

// Only fixed rooms in the teaching building have coordinates. In particular a
// doctor or service can move without the floor plan having been redrawn.
function matchesFloor(doctor: Doctor, place: Place) {
  return doctor.room.startsWith(`${place.floor}F · `) && doctor.department === place.name
}

export function resolveLocation(to: string, clinic: string, doctors: Doctor[], services: ServiceItem[]) {
  if (!clinic && !to) return { place: lobby, label: '', locations: [] }
  const doctor = /^[1-9]\d*$/.test(clinic) ? doctors.find((d) => d.id === Number(clinic)) : undefined
  const name = clinic ? (doctor?.department ?? '') : to
  const isDesk = !clinic && (name === '1F · 门诊药房' || services.some((s) => s.destination === name))
  const matches = doctor ? [doctor] : doctors.filter((d) => d.department === name)
  const place = places.find((p) =>
    isDesk ? name === `${p.floor}F · ${p.name}` : name === p.name && matches.every((d) => matchesFloor(d, p)),
  )
  return {
    place,
    label: isDesk ? '办理地点' : matches.length ? name : '',
    locations: isDesk ? [name] : matches.map((d) => `${d.name} · ${d.room}`),
  }
}

export function searchPlaces(query: string, doctors: Doctor[], services: ServiceItem[]) {
  const tidy = (s: string) => s.normalize('NFKC').replace(/[\s·]/g, '').toLowerCase()
  const includes = (s: string) => tidy(s).includes(term)
  const term = tidy(query)
  if (!term) return []
  const describe = (d: Doctor) => `${d.name} ${d.room.split(' · ')[1] ?? d.room}`
  // A room number can also appear inside an unrelated service code or name.
  // Prefer actual rooms on the map and keep all doctors sharing that room.
  if (/^(?:\d+f)?\d+$/.test(term)) {
    const rooms = places.flatMap((place) => {
      const people = doctors.filter((d) => {
        if (!matchesFloor(d, place)) return false
        const room = tidy(d.room)
        return room === term || room === `${place.floor}f${term}`
      })
      return people.length ? [{ place, detail: people.map(describe).join('、') }] : []
    })
    if (rooms.length) return rooms
  }
  return places.flatMap((place) => {
    const floor = floors[place.floor - 1]!
    const address = `${place.floor}F · ${place.name}`
    const people = doctors
      .filter((d) => matchesFloor(d, place) && (includes(d.name) || includes(d.room)))
      .map(describe)
    const items = services.filter((s) => s.destination === address && includes(s.name)).map((s) => s.name)
    const detail = people.concat(items).join('、')
    return detail || includes(address) || includes(floor.name) ? [{ place, detail }] : []
  })
}

// Shared plan coordinates for both renderers. +x is east, +z is south.
// Units are illustrative, not surveyed distances or travel times.
export type Point = readonly [x: number, z: number]
export const bays = [-5, 0, 5]
export const entrance: Point = [0, 5.58]
export const ramp: Point = [-1.04, 5.58]
export const lift: Point = [-1.04, 3.12]
export const stairs: Point = [5.65, 1.24]
export const aisle = 0.22
export const door = -1.02
export function routePoints(view: MapView): Point[] {
  const { floor, targetFloor, slot, mode } = view
  const viaLift = mode === 'accessible'
  const bay = bays[slot]
  if (bay === undefined || !floors[targetFloor - 1] || (floor !== 1 && floor !== targetFloor)) return []
  const start = floor === 1 ? (viaLift ? ramp : entrance) : viaLift ? lift : stairs
  if (floor === 1 && targetFloor > 1 && viaLift) return [start, lift]
  const end: Point = floor === targetFloor ? [bay, door] : stairs
  if (end[0] === start[0]) return [start, end]
  return [start, [start[0], aisle], [end[0], aisle], end]
}

export function buildRouteSegments(place: Place, mode: RouteMode): RouteSegment[] {
  const { floor, slot, name } = place
  const accessible = mode === 'accessible'
  const from = accessible ? '南侧无障碍坡道' : '南侧正门'
  const entry = { floor: 1, title: `1F · ${from}`, detail: '' }
  if (floor === 1) {
    entry.detail = accessible ? '沿坡道进入门诊大厅，直行至主通道。' : '进入门诊大厅，沿中央通道直行。'
    return [
      entry,
      {
        floor,
        title: ['左转至挂号收费窗口', accessible ? '稍向右进入候诊大厅' : '正前方即是候诊大厅', '右转至门诊药房'][
          slot
        ]!,
        detail: [
          '按窗口提示办理挂号或缴费。',
          '请留意叫号屏或到导诊台咨询。',
          '核对缴费状态，凭取药信息等候叫号。',
        ][slot]!,
      },
    ]
  }
  entry.detail = accessible ? '沿坡道进入大厅，前往中央直梯。' : '到主通道右转，前往东侧扶梯。'
  const directions = accessible
    ? ['左转，前往走廊西侧。', '稍向右，前往走廊中部。', '右转，前往走廊东侧。']
    : ['沿走廊向西直行，经过中间诊区。', '沿走廊向西，前往走廊中部。', '出扶梯后，前往邻近的东侧诊区。']
  return [
    entry,
    {
      floor,
      title: `乘${accessible ? '无障碍直梯' : '东侧扶梯'}至 ${floor}F`,
      detail: directions[slot]!,
    },
    {
      floor,
      title: `到达${name}`,
      detail: floor === 2 ? '请核对缴费状态和项目办理地点。' : '请以就诊凭证和现场叫号为准。',
    },
  ]
}

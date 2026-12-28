import type { Doctor } from '../../types'

export type RouteMode = 'standard' | 'accessible'

export type ZoneKind = 'service' | 'lobby' | 'pharmacy' | 'check' | 'lab' | 'treat' | 'clinic'

export interface FloorMeta {
  floor: number
  label: string
  subtitle: string
  accent: string
  tint: string
}

export interface RouteSegment {
  id: string
  floor: number
  title: string
  detail: string
  badge: string
  kind: 'entrance' | 'vertical' | 'corridor' | 'destination'
}

export interface ResolvedTarget {
  valid: boolean
  floor: number
  slot: number
  place: string
  reason?: string
}

export const FLOOR_META: readonly FloorMeta[] = [
  { floor: 1, label: '1F', subtitle: '门诊服务', accent: '#007d71', tint: '#e4f6f2' },
  { floor: 2, label: '2F', subtitle: '医技中心', accent: '#2563a8', tint: '#e8f1fb' },
  { floor: 3, label: '3F', subtitle: '内科诊室', accent: '#0f766e', tint: '#e5f5f3' },
  { floor: 4, label: '4F', subtitle: '专科诊室', accent: '#4a55a2', tint: '#eceefa' },
]

export function floorMeta(floor: number): FloorMeta {
  return FLOOR_META[floor - 1] ?? FLOOR_META[0]!
}

/** 根据地点名称返回语义分类，用于三维设施建模、铭牌配色与二维图例 */
export function zoneKind(place: string, floor: number, slot: number): ZoneKind {
  if (place.includes('药房')) return 'pharmacy'
  if (place.includes('挂号') || place.includes('收费')) return 'service'
  if (place.includes('候诊') || place.includes('大厅')) return 'lobby'
  if (place.includes('检查')) return 'check'
  if (place.includes('检验')) return 'lab'
  if (place.includes('处置')) return 'treat'
  if (floor === 1 && slot === 0) return 'service'
  if (floor === 1 && slot === 2) return 'pharmacy'
  return 'clinic'
}

export function zoneTag(kind: ZoneKind): string {
  switch (kind) {
    case 'pharmacy':
      return '取药窗口'
    case 'service':
      return '收费服务'
    case 'lobby':
      return '导诊候诊'
    case 'check':
      return '影像检查'
    case 'lab':
      return '检验采血'
    case 'treat':
      return '护理处置'
    default:
      return '门诊诊室'
  }
}

export function zoneAccent(kind: ZoneKind): string {
  switch (kind) {
    case 'pharmacy':
      return '#0f8a61'
    case 'service':
      return '#0e7490'
    case 'lobby':
      return '#475569'
    case 'check':
      return '#2563eb'
    case 'lab':
      return '#0891b2'
    case 'treat':
      return '#c2410c'
    default:
      return '#007d71'
  }
}

/**
 * 严格校验传入 start 是否落在 rooms 矩阵内。
 * 地址未收录或越界时返回 valid: false，绝不静默导向 1F 默认位置。
 */
export function resolveTarget(rooms: string[][], start: number): ResolvedTarget {
  if (!Number.isInteger(start) || start < 0 || rooms.length === 0) {
    return { valid: false, floor: 1, slot: 0, place: '', reason: '当前地点未收录在楼层图中，请向一楼导诊台核对。' }
  }
  const floor = Math.floor(start / 3) + 1
  const slot = start % 3
  const row = rooms[floor - 1]
  const place = row?.[slot]?.trim() ?? ''
  if (!row || !place) {
    return {
      valid: false,
      floor: 1,
      slot: 0,
      place: '',
      reason: '该楼层或诊区编号超出当前导览图范围，请按凭证文字地址前往。',
    }
  }
  return { valid: true, floor, slot, place }
}

/**
 * 生成从 1F 正门/无障碍坡道出发的分段路径步骤。
 * - accessible: 1F 无障碍坡道 -> 中央直梯厅(x=0) -> 目标楼层 -> 左右/直行
 * - standard: 1F 正门 -> 东侧扶梯/楼梯(x=4.65) -> 目标楼层 -> 主通道前往
 */
export function buildRouteSegments(
  floor: number,
  slot: number,
  place: string,
  mode: RouteMode,
  doctors: Doctor[],
): RouteSegment[] {
  const segments: RouteSegment[] = []
  const accessible = mode === 'accessible'

  if (floor === 1) {
    segments.push({
      id: 's-entry',
      floor: 1,
      kind: 'entrance',
      badge: accessible ? '无障碍入口' : '1F 入口',
      title: accessible ? '经一楼南侧无障碍坡道进入大厅' : '从一楼南侧正门进入大厅',
      detail: accessible
        ? '轮椅、推车及行动不便患者可沿左侧缓坡平稳进入，坡道出口直连导诊大厅。'
        : '进门前方为候诊大厅与导诊台，可先核对就诊凭证与诊区提示。',
    })
    const dir =
      slot === 0
        ? '面向大厅向左直行，前往左侧挂号收费窗口区域'
        : slot === 1
          ? '沿中央主通道向前直行进入候诊大厅'
          : '面向大厅向右直行，前往右侧门诊药房取药窗口'
    segments.push({
      id: 's-dest',
      floor: 1,
      kind: 'destination',
      badge: '1F 到达',
      title: `到达 1F · ${place}`,
      detail: `${dir}。${slot === 2 ? '请核对处方已缴费与叫号提示后取药。' : ''}`,
    })
    return segments
  }

  segments.push({
    id: 's-entry',
    floor: 1,
    kind: 'entrance',
    badge: '第 1 段 · 1F',
    title: accessible ? '经一楼无障碍坡道至中央直梯厅' : '从一楼正门右转前往东侧扶梯',
    detail: accessible
      ? '进入大厅后沿中央导视带直行约 10 米即达无障碍直梯（含低位按钮与盲文提示）。'
      : '进入大厅后沿东侧通道直行，经过药房前廊至东侧自动扶梯/步梯口。',
  })

  segments.push({
    id: 's-vert',
    floor,
    kind: 'vertical',
    badge: accessible ? `直梯 → ${floor}F` : `扶梯 → ${floor}F`,
    title: accessible ? `乘坐中央无障碍直梯上至 ${floor}F` : `沿东侧扶梯 / 楼梯上至 ${floor}F`,
    detail: accessible
      ? `直达 ${floor}F 中央电梯厅（${floorMeta(floor).subtitle}），全程无台阶。`
      : `到达 ${floor}F 东侧梯厅后面向西侧主走廊（${floorMeta(floor).subtitle}）。`,
  })

  const corridorDir = accessible
    ? ['出电梯厅后左转沿主走廊西行至左侧诊区', '出电梯厅后向前直行进入中央诊区', '出电梯厅后右转沿主走廊东行至右侧诊区'][slot] ??
      '沿主走廊前往目标区域'
    : ['出扶梯口后沿主走廊向左（西）直行穿过中央大厅至最西侧区域', '出扶梯口后沿主走廊向左（西）直行至中央区域', '出扶梯口后左转紧邻右侧区域即可到达'][slot] ??
      '沿主走廊前往目标区域'

  segments.push({
    id: 's-corridor',
    floor,
    kind: 'corridor',
    badge: `第 3 段 · ${floor}F`,
    title: `${floor}F 公共走廊通行`,
    detail: `${corridorDir}。走廊设无障碍扶手与候诊座席。`,
  })

  const docSummary = doctors.length
    ? doctors.map((d) => `${d.room.replace(/^[1-9]F · /, '')} ${d.name}（${d.title}）`).join('，')
    : floor === 2
      ? '请先核对项目已缴费，凭就诊凭证在对应窗口等候叫号。'
      : '请按诊区叫号屏提示依次就诊。'

  segments.push({
    id: 's-dest',
    floor,
    kind: 'destination',
    badge: `${floor}F 到达`,
    title: `到达 ${floor}F · ${place}`,
    detail: docSummary,
  })

  return segments
}

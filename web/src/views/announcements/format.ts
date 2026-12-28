// 公开候诊语音播报白名单格式化模块（纯函数、零外部依赖）。
// 只接受正整数队号与规范诊室号，从机制上杜绝朗读姓名、卡号、病情及服务端自由文本。

const SPOKEN_DIGITS = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'] as const
const FLOOR_NAMES = ['', '一', '二', '三', '四', '五', '六', '七', '八', '九'] as const

const ROOM_WITH_FLOOR_RE = /^\s*([1-9])(?:F|楼)\s*(?:[·\-—\s]+)?(\d{2,4})(?:\s*号?诊室)?\s*$/i
const ROOM_NUMBER_ONLY_RE = /^\s*(\d{2,4})(?:\s*号?诊室)?\s*$/

export interface FormattedTicket {
  /** 与 web/src/utils.ts ticket(n) 一致的屏幕视觉号，如 A012 */
  visual: string
  /** 逐位汉字读法，如 零一二 */
  digits: string
}

export interface ParsedRoom {
  /** 规范楼层读法，如 三楼；无楼层时为 null */
  floorSpoken: string | null
  /** 逐位诊室号读法，如 三零一诊室 */
  roomSpoken: string
}

export interface AnnouncementPayload {
  /** 最终交由本地中文语音引擎朗读的白名单文本 */
  text: string
  /** 屏幕显示用队号，如 A012 */
  visualTicket: string
  /** 诊室号是否通过严格白名单解析 */
  hasRoom: boolean
}

function digitsToSpoken(rawDigits: string): string {
  let out = ''
  for (const ch of rawDigits) {
    const idx = ch.charCodeAt(0) - 48
    const word = idx >= 0 && idx <= 9 ? SPOKEN_DIGITS[idx] : undefined
    if (word === undefined) return ''
    out += word
  }
  return out
}

/**
 * 格式化正整数队列号。
 * 对照 utils.ts：ticket(n) = 'A' + String(n).padStart(3, '0')
 * A001 -> 零零一，A012 -> 零一二，A105 -> 一零五，A1024 -> 一零二四。
 */
export function formatTicketSpoken(queueNo: unknown): FormattedTicket | null {
  if (typeof queueNo !== 'number' || !Number.isSafeInteger(queueNo) || queueNo <= 0 || queueNo > 999999) {
    return null
  }
  const padded = String(queueNo).padStart(3, '0')
  const digits = digitsToSpoken(padded)
  if (!digits) return null
  return {
    visual: 'A' + padded,
    digits,
  }
}

/**
 * 仅允许匹配规范诊室格式（例如 "3F · 301"、"4F · 402"、"301"、"3楼305诊室"）。
 * 任何包含自由文本、姓名、备注、科室名或特殊字符的输入均返回 null。
 */
export function parseRoomWhitelist(room: unknown): ParsedRoom | null {
  if (typeof room !== 'string') return null
  const floorMatch = ROOM_WITH_FLOOR_RE.exec(room)
  if (floorMatch) {
    const floorDigit = Number(floorMatch[1])
    const floorWord = FLOOR_NAMES[floorDigit]
    const roomDigits = floorMatch[2]
    if (!floorWord || !roomDigits) return null
    const spokenNum = digitsToSpoken(roomDigits)
    if (!spokenNum) return null
    return {
      floorSpoken: floorWord + '楼',
      roomSpoken: spokenNum + '诊室',
    }
  }
  const numberMatch = ROOM_NUMBER_ONLY_RE.exec(room)
  if (numberMatch) {
    const roomDigits = numberMatch[1]
    if (!roomDigits) return null
    const spokenNum = digitsToSpoken(roomDigits)
    if (!spokenNum) return null
    return {
      floorSpoken: null,
      roomSpoken: spokenNum + '诊室',
    }
  }
  return null
}

/**
 * 生成严格受限的叫号播报文本。
 * 刻意只接收 queueNo 与 room，绝不读取 department、realName、cardId 等字段。
 */
export function buildAnnouncementText(input: {
  queueNo: unknown
  room?: unknown
}): AnnouncementPayload | null {
  const formatted = formatTicketSpoken(input.queueNo)
  if (!formatted) return null
  const parsedRoom = parseRoomWhitelist(input.room)
  if (!parsedRoom) {
    return {
      text: `请A${formatted.digits}号就诊，请看屏幕提示`,
      visualTicket: formatted.visual,
      hasRoom: false,
    }
  }
  return {
    text: `请A${formatted.digits}号到${parsedRoom.floorSpoken ?? ''}${parsedRoom.roomSpoken}就诊`,
    visualTicket: formatted.visual,
    hasRoom: true,
  }
}

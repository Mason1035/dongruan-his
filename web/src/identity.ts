const weights = [7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2]
export function checkDigit(prefix: string) {
  const sum = weights.reduce((n, weight, i) => n + weight * Number(prefix[i]), 0)
  return '10X98765432'.charAt(sum % 11)
}

type Identity = { idNumber: string; age: number; gender: '男' | '女' } | { error: string }

// Use the hospital's calendar day, never the device's local date or a selected appointment day.
export function readIdentity(input: string, today: string): Identity {
  const idNumber = input.trim().toUpperCase()
  if (!idNumber) return { error: '请填写身份证号码' }
  if (!/^\d{17}[\dX]$/.test(idNumber)) return { error: '请填写18位号码，末位可以是 X' }
  if (!/^(1[1-5]|2[1-3]|3[1-7]|4[1-6]|5[0-4]|6[1-5]|71|8[12])/.test(idNumber) ||
    idNumber.slice(4, 6) === '00') return { error: '请核对前六位地址码' }
  const date = idNumber.slice(6, 14)
  const iso = date.slice(0, 4) + '-' + date.slice(4, 6) + '-' + date.slice(6)
  const birth = new Date(iso + 'T00:00:00Z')
  if (!Number.isFinite(birth.valueOf()) || birth.toISOString().slice(0, 10) !== iso)
    return { error: '身份证中的出生日期无效' }
  if (!today) return { error: '暂时无法核对年龄，请检查网络后刷新' }
  const age = Number(today.slice(0, 4)) - Number(iso.slice(0, 4)) - Number(today.slice(5) < iso.slice(5))
  if (iso > today || age > 120) return { error: '请核对身份证中的出生日期和年龄' }
  if (idNumber.slice(14, 17) === '000') return { error: '身份证顺序码无效' }
  if (idNumber[17] !== checkDigit(idNumber)) return { error: '身份证校验位不正确，请核对号码' }
  return { idNumber, age, gender: Number(idNumber[16]) % 2 ? '男' : '女' }
}

/** Blur only. Card numbers remain legible, personal numbers must never become the submitted mask. */
export function maskLoginNumber(value: string) {
  if (/^1[3-9][0-9]{9}$/.test(value)) return value.slice(0, 3) + '****' + value.slice(-4)
  if (/^[0-9]{17}[0-9Xx]$/.test(value)) return value.slice(0, 3) + '***********' + value.slice(-4)
  return value
}

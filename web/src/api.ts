import axios from 'axios'
const entrance = import.meta.env.MODE === 'patient-app' ? 'patient' : location.pathname.replaceAll('/', '')
export const portal = ['workbench', 'admin', 'patient'].includes(entrance) ? entrance : ''
const selectorKey = 'dr-tab-' + portal
export class ApiFailure extends Error {
  readonly status?: number
  readonly retryAfterSeconds?: number
  constructor(message: string, status?: number, retryAfter?: string) {
    super(message)
    this.status = status
    const seconds = Number(retryAfter)
    if (status === 429 && Number.isSafeInteger(seconds) && seconds > 0) this.retryAfterSeconds = seconds
  }
}
const http = axios.create({ baseURL: '/api', timeout: 18000 })
export function token() {
  return portal ? sessionStorage.getItem(selectorKey) || '' : ''
}
export function signIn(value: string) {
  sessionStorage.setItem(selectorKey, value)
}
export function clear() {
  sessionStorage.removeItem(selectorKey)
}
export async function api<T>(url: string, data?: unknown, method?: string): Promise<T> {
  // The simulated wallet is independent of staff and patient logins.
  const session = url.startsWith('/simulator/') ? '' : token()
  return apiFor<T>(session, url, data, method)
}

// The selector identifies a tab. Only the HttpOnly cookie can authenticate this session.
export async function apiFor<T>(session: string, url: string, data?: unknown, method?: string): Promise<T> {
  try {
    const result = await http({
      url,
      method: method || (data === undefined ? 'GET' : 'POST'),
      data,
      headers: { 'X-Session': session, 'X-Portal': portal },
    })
    if (result.data?.status !== 200) throw new Error('响应格式有误')
    if (import.meta.env.MODE === 'patient-app' &&
        (url === '/login' || url === '/account/switch' || url.split('?')[0] === '/board') &&
        result.data.list?.actor?.role !== 'PATIENT') {
      // Reject even a successful response if the server sent a different portal's session.
      if (session && token() === session) {
        clear()
        window.dispatchEvent(new Event('session-expired'))
      }
      throw new Error('此应用仅限患者使用，请用就诊卡账号登录。')
    }
    return result.data.list as T
  } catch (e) {
    if (axios.isAxiosError(e)) {
      if (e.response?.status === 401 && session && token() === session && url != '/login') {
        clear()
        window.dispatchEvent(new Event('session-expired'))
      }
      throw new ApiFailure(
        e.response?.data?.msg || (e.response?.status === 400 ? '请检查输入格式' : '服务连接失败，请稍后重试'),
        e.response?.status,
        e.response?.headers?.['retry-after'],
      )
    }
    throw e
  }
}

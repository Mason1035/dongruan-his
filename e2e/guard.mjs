export default async function check(config) {
  const { baseURL } = config.projects[0].use
  const local = new URL(baseURL)
  if (
    local.protocol !== 'http:' ||
    local.hostname !== '127.0.0.1' ||
    !local.port ||
    ['8092', '8093', '8094', '8095', '8096'].includes(local.port)
  )
    throw new Error('测试只支持回环地址和独立端口')
  const result = await fetch(new URL('/api/hello', local), {
    redirect: 'error',
    signal: AbortSignal.timeout(8000),
  })
  const { list: mode } = await result.json()
  if (
    !result.ok ||
    mode?.application !== 'dongruan-his' ||
    mode.demo !== true ||
    mode.sample !== true ||
    mode.ai
  )
    throw new Error('测试需使用独立的 local 内存样例库，关闭外部模型')
  for (let i=0;i<45;i++) {
    const response=await fetch(new URL('/api/appointments/week',local),{redirect:'error',signal:AbortSignal.timeout(8000)})
    const week=response.ok && (await response.json()).list
    if (week?.length===7 && week.every(day=>day.doctors?.length>0)) return
    await new Promise(resolve=>setTimeout(resolve,500))
  }
  throw new Error('服务启动后始终未读到完整的七日排班，停止运行用例')
}

import type { Availability, Device } from './records'
const pad=(n:number)=>String(n).padStart(2,'0')
const text=(n:number)=>pad(Math.floor(n/60))+':'+pad(n%60)
const timestamp=(s:string)=>Date.parse(s.slice(0,19)+'+08:00')
export function machineSlots(day:string, machine:Device, busy:Availability['busy'], clock:number) {
  const out: {time:string;end:string;at:string;available:boolean}[]=[]
  if(!machine.enabled || !Number.isInteger(machine.minutes) || machine.minutes<5 || machine.minutes>120
      || machine.openHour<0 || machine.closeHour>24 || machine.openHour>=machine.closeHour)return out
  const occupied=busy.filter(r=>r.code===machine.code)
  for(let m=machine.openHour*60;m+machine.minutes<=machine.closeHour*60;m+=machine.minutes){
    const time=text(m),at=day+'T'+time+':00',start=timestamp(at),end=start+machine.minutes*60000
    if(!Number.isFinite(start)||start<Math.floor(clock/60000)*60000||start>clock+30*86400000)continue
    out.push({time,end:text(m+machine.minutes),at,available:!occupied.some(r=>timestamp(r.start)<end && timestamp(r.end)>start)})
  }
  return out
}

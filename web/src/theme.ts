import { ref } from 'vue'
import { portal } from './api'
import './css/night.css'

// Only a display preference is shared between users of the same terminal.
// Public displays and the simulation wallet always have their own palette.
const key='dr-night-'+portal
export const night=ref(false)
function setTheme(value:boolean){
  night.value=!!portal && value
  document.documentElement.classList.toggle('dr-night',night.value)
}
if(portal) {
  try { setTheme(localStorage.getItem(key)==='on') } catch {setTheme(false)}
  window.addEventListener('storage',event=>{if(event.key===key)setTheme(event.newValue==='on')})
}
export function toggleTheme(){
  setTheme(!night.value)
  try{ localStorage.setItem(key,night.value?'on':'off') }catch{ /* This tab can still switch. */ }
}

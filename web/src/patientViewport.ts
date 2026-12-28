import { portal } from './api'

// The visual viewport shrinks with the keyboard even in webviews where 100dvh
// still reflects the full screen. Preserve native page zoom.
if(portal==='patient'){
  const root=document.documentElement
  root.classList.add('patient-viewport')
  const viewport=window.visualViewport
  let frame=0
  function fit(){
    cancelAnimationFrame(frame)
    frame=requestAnimationFrame(()=>{
      const height=Math.round(viewport?.height || window.innerHeight)
      const editing=document.activeElement?.matches('input,textarea,select') && (viewport?.scale||1)<=1.05
      const compact=!!editing && (height<500 || height<window.innerHeight-120)
      root.classList.toggle('keyboard-open',compact)
      if(compact){
        root.style.setProperty('--usable-height',height+'px')
        const target=document.activeElement
        if(target instanceof HTMLElement && (target.getBoundingClientRect().bottom>height-65 || target.getBoundingClientRect().top<8))
          target.scrollIntoView({block:'center',behavior:'instant'})
      }else root.style.removeProperty('--usable-height')
    })
  }
  viewport?.addEventListener('resize',fit)
  window.addEventListener('resize',fit)
  document.addEventListener('focusin',fit)
  document.addEventListener('focusout',fit)
  window.addEventListener('pageshow',fit)
}

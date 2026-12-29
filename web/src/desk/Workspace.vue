<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useHis, visible, type Nav } from '../store'
import { roles, vid } from '../utils'
import { portal } from '../api'
import { remember, storedKeys, swap, useTabs } from './workspace'
import DeskPage from './DeskPage.vue'
import TabRail from './TabRail.vue'
import ThemeToggle from '../views/ThemeToggle.vue'
import TodoPanel from './TodoPanel.vue'
import './workspace.css'

const props=defineProps<{page:Nav; allow:(keys:string[])=>Promise<boolean>}>()
const h=useHis(), router=useRouter(), route=useRoute()
const admin=portal==='admin'
const actor=h.board.actor
const campus = computed(() => admin && actor.account !== 'ROOT' && props.page.key !== 'guide' && props.page.key !== 'insights')
const modifier=/Mac/.test(navigator.platform)?'⌘':'Ctrl'
const key='dr-ui-'+portal+'-'+actor.account+'-'
const list=visible(h.role).filter(n=>!['assistant-config','governance'].includes(n.key)||actor.account==='ROOT')
const menu=(k:string)=>list.find(n=>n.key===k)
const adminGroups=[
  {title:'运营管理',keys:['operations','insights','schedule','directory','tariff','templates','pricing','machines','corrections','experience']},
  {title:'管理工具',keys:['staff','governance','cards','security','knowledge','assistant-config','settings','guide']},
  {title:'业务监管',keys:['trace','log','home','queue','billing','clinic','triage','tests','pharmacy']},
]
const groups=admin?adminGroups:[...new Set(list.map(n=>n.group))].map(title=>({title,keys:list.filter(n=>n.group===title).map(n=>n.key)}))
const recent=ref(storedKeys(key+'recent',list)), favorites=ref(storedKeys(key+'stars',list))
const pinned=ref(storedKeys(key+'pinned',list)), open=ref([...pinned.value])
const { tabs, latest, add, remove }=useTabs(open,pinned,menu)
const pages=computed(()=>open.value.map(menu).filter((x):x is Nav=>!!x))
const current=computed(()=>props.page.key)
const at=ref<HTMLElement>()
const query=ref(''), folded=ref<string[]>([])
const screen=ref(window.innerWidth<=960), mobile=ref(false)
const pop=ref(''), outer=ref<HTMLElement>(), launcher=ref<HTMLInputElement>()
const top=ref<HTMLElement>(), navSearch=ref<HTMLInputElement>()
const denied=ref('')
const hasSearch=h.can('REG','DOCTOR')
const pendingJump=ref<{key:string; term:string; state:string; id:number}>()
const readOption=(n:string,init:boolean)=>{
  try { const s=localStorage.getItem(key+n);return s===null?init:s==='true' } catch {return init}
}
const mini=ref(readOption('mini',window.innerWidth<=1179)), dense=ref(readOption('compact',false))
const currentCompact=computed(()=>mini.value&&!screen.value)
const compactMenu=computed(()=>screen.value&&!mobile.value)
const positions=new Map<string,number>()
const activeNodes=(keys:string[])=>keys.map(menu).filter((n):n is Nav=>!!n)
const found=(keys:string[])=>activeNodes(keys).filter(n=>!query.value || (n.label+n.group).includes(query.value))
const navs=computed(()=>groups.map(g=>({...g, rows:found(g.keys)})).filter(g=>g.rows.length))
const showDates=computed(()=>h.day===h.today?'今日':h.day)
const unread=computed(()=>(h.board.bulletins||[]).filter(m=>!m.read).length + (h.board.messages || []).filter(m=>m.id>h.board.read).length)
const taskCount=computed(()=>{
  if (admin) return h.board.doctors.filter(d=>d.temporaryClosure || d.remaining<=0).length
  if(h.role==='NURSE')return h.board.nurseTodos?.length||0
  if (h.role==='DOCTOR') return (h.board.alertCount||0)+h.workingVisits.filter(v=>['IN_VISIT','WAITING','CALLED'].includes(v.visitState)).length
  return h.workingOrders.filter(o=>h.role==='REG'?o.orderState==='UNPAID':o.orderState==='PAID'&&(h.role==='PHARMACY'?o.kind==='RX':o.kind===h.role)).length
})
function toggle() {
  if (screen.value) mobile.value=!mobile.value
  else {mini.value=!mini.value;remember(key+'mini',mini.value)}
  query.value=''
}
function density(b:boolean){dense.value=b;remember(key+'compact',b)}
function favorite(k:string){favorites.value=swap(favorites.value,k);remember(key+'stars',favorites.value)}
function pin(k:string){pinned.value=swap(pinned.value,k);remember(key+'pinned',pinned.value)}
function closeMenus(){ pop.value='';mobile.value=false;query.value='' }
function dropdown(name:string){
  query.value=''
  pop.value=pop.value===name?'':name
  if (pop.value==='apps') nextTick(()=>launcher.value?.focus())
}
function openMenu(){
  if (compactMenu.value||currentCompact.value) toggle()
  nextTick(()=>navSearch.value?.focus())
}
function go(k:string) {
  if (!menu(k)) return
  closeMenus()
  if (k!==current.value) void router.push('/'+k)
}
async function close(keys:string[]){
  const targets=keys.filter(k=>!pinned.value.includes(k))
  const remain=open.value.filter(k=>!targets.includes(k))
  if (h.busy || !remain.length || !(await props.allow(targets))) return
  if (targets.includes(current.value)){
    const fallback=recent.value.find(k=>remain.includes(k))||remain.at(-1)!
    await router.push('/'+fallback)
    if (targets.includes(current.value)) return
  }
  remove(targets)
  targets.forEach(k=>positions.delete(k))
}
function jump(module:string,id=0,state=''){
  if (!menu(module)||h.busy||h.offline) return
  if (module!=='triage' && id && !h.visit(id)) return
  go(module)
  pendingJump.value={key:module,id,term:id?vid(id):'',state}
}
function search() {
  if (hasSearch) {closeMenus(); h.show='search'}
  else if (admin) dropdown('apps')
  else {
    const k=h.role==='NURSE'?'triage':h.role==='PHARMACY'?'pharmacy':'tests'
    go(k)
    pendingJump.value={key:k,term:'',id:0,state:'PAID'}
  }
}
function keyboard(e:KeyboardEvent){
  if(e.key==='Escape'){closeMenus();return}
  if (!(e.metaKey||e.ctrlKey)||e.isComposing||h.show||h.checkout||h.detailId||
    document.querySelector('dialog[open], .el-overlay:not([style*="display: none"]) [role="dialog"]')) return
  if (e.key.toLowerCase()==='k') {e.preventDefault();search()}
  if (e.key==='/' && !e.shiftKey){e.preventDefault();openMenu()}
}
function outside(e:Event){if (pop.value && !top.value?.contains(e.target as Node)) { pop.value=''; query.value='' }}
function resize(){ screen.value=window.innerWidth<=960; if (!screen.value) mobile.value=false }
onMounted(()=>{
  window.addEventListener('resize',resize)
  document.addEventListener('keydown',keyboard)
  document.addEventListener('pointerdown',outside)
})
onBeforeUnmount(()=>{
  window.removeEventListener('resize',resize)
  document.removeEventListener('keydown',keyboard)
  document.removeEventListener('pointerdown',outside)
})
watch(()=>route.params.page,k=>{
  if (k && !menu(String(k))) denied.value='当前工号没有该页面的访问权限，已返回可用工作台。'
},{immediate:true})
watch(current,async(k,prev)=>{
  if (prev && at.value) positions.set(prev,at.value.scrollTop)
  closeMenus()
  add(k)
  recent.value=[k,...recent.value.filter(s=>s!==k)].slice(0,6)
  remember(key+'recent',recent.value)
  if (prev && (!route.params.page || menu(String(route.params.page)))) denied.value=''
  if (pendingJump.value?.key!==k) pendingJump.value=undefined
  await nextTick()
  if (at.value) at.value.scrollTop=positions.get(k)||0
},{immediate:true,flush:'pre'})
</script>
<template>
  <div ref="outer" class="dr-work" :data-campus-photo="campus ? '' : undefined" :class="[admin?'ops':'staff-console',{tight:dense,collapsed:currentCompact,mobile}]">
    <header ref="top" class="desk-top">
      <RouterLink class="desk-brand" :to="'/'+list[0]!.key" aria-label="东软云医疗工作台首页">
        <img src="/mark.svg" width="34" height="34" alt=""/><strong>东软云医疗</strong>
      </RouterLink>
      <button class="desk-tool desk-collapse" :aria-expanded="screen?mobile:!mini" :aria-label="admin?'管理导航菜单':'展开或折叠导航'" @click="toggle"><I :name="currentCompact?'PanelLeftOpen':'PanelLeftClose'" :size="19"/></button>
      <div class="desk-place"><span>东软云医院 · 门诊楼</span><b v-if="actor.unit">{{actor.unit}}</b></div>
      <button class="desk-module" :aria-expanded="pop==='apps'" aria-label="切换工作模块" @click="dropdown('apps')">
        <I name="LayoutGrid" :size="17"/><span>{{admin?'管理中心':'医护工作台'}}</span><I name="ChevronDown" :size="14"/>
      </button>
      <div class="stretch"></div>
      <button class="desk-search" :aria-label="hasSearch?'搜索患者或就诊号':admin?'搜索功能':'搜索本科患者与项目'" @click="search">
        <I name="Search" :size="17"/><span>{{ hasSearch?'搜索患者、就诊号或卡号':admin?'搜索管理功能':'搜索患者或项目' }}</span><kbd>{{modifier}} K</kbd>
      </button>
      <button v-if="!admin" class="desk-assistant" aria-label="云医助手" @click="pop='';h.show='assistant'"><I name="Sparkles" :size="17" /><span>云医助手</span></button>
      <button class="desk-tool fast" title="常用功能与最近访问" aria-label="常用功能与最近访问" :aria-expanded="pop==='recent'" @click="dropdown('recent')"><I name="Star" :size="18"/></button>
      <button class="desk-tool todo" :title="'待办 '+taskCount+' 项'" :aria-label="'待办事项 '+taskCount" :aria-expanded="pop==='todos'" @click="dropdown('todos')"><I name="ListChecks" :size="20"/><em v-if="taskCount">{{ taskCount>99?'99+':taskCount }}</em></button>
      <button class="desk-tool" title="消息通知" aria-label="消息通知" @click="pop='';h.show='notifications'"><I name="Bell" :size="19"/><em v-if="unread">{{unread>99?'99+':unread}}</em></button>
      <button class="desk-tool prefs" title="工作台设置" aria-label="工作台设置" :aria-expanded="pop==='settings'" @click="dropdown('settings')"><I name="Settings" :size="18"/></button>
      <button class="desk-profile" :aria-label="admin?'管理账号':'账号与岗位'" @click="pop='';h.show='identity'">
        <b>{{actor.name[0]}}</b><span>{{actor.name}}<small>{{roles[h.role]}} · {{actor.account}}</small></span><I name="ChevronDown" :size="14"/>
      </button>
      <div v-if="pop" class="desk-fly desk-dropdown" :class="'fly-'+pop" @keydown.esc="pop=''">
        <template v-if="pop==='apps'">
          <label class="desk-find"><I name="Search" :size="16"/><input ref="launcher" v-model.trim="query" type="search" aria-label="筛选可用模块" placeholder="搜索当前岗位功能" @keydown.enter.prevent="navs[0]?.rows[0] && go(navs[0].rows[0].key)"/></label>
          <section v-for="group in navs" :key="group.title">
            <h4>{{group.title}}</h4>
            <button v-for="n in group.rows" :key="n.key" @click="go(n.key)"><I :name="n.icon" :size="16"/>{{n.label}}<I v-if="n.key===current" class="last" name="Check" :size="15"/></button>
          </section>
          <p v-if="!navs.length">没有匹配的功能</p>
        </template>
        <template v-if="pop==='recent'">
          <h4>常用功能</h4>
          <button v-for="n in activeNodes(favorites)" :key="n.key" @click="go(n.key)"><I :name="n.icon"/>{{n.label}}</button>
          <p v-if="!favorites.length">点击菜单旁的星号添加常用功能。</p>
          <h4>最近访问</h4>
          <button v-for="n in activeNodes(recent)" :key="n.key" @click="go(n.key)"><I :name="n.icon"/>{{n.label}}</button>
        </template>
        <template v-if="pop==='settings'">
          <h4>信息密度</h4>
          <div class="density">
            <button :aria-pressed="!dense" @click="density(false)"><I name="AlignJustify" :size="16"/>舒适</button>
            <button :aria-pressed="dense" @click="density(true)"><I name="ListFilter" :size="16"/>紧凑</button>
          </div>
          <ThemeToggle/>
          <button @click="pop='';h.show='identity'"><I name="CircleUserRound" :size="17"/>账号与安全</button>
          <h4>快捷键</h4><p>搜索　Ctrl / ⌘ + K<br/>定位菜单　Ctrl / ⌘ + /<br/>切换相邻标签　← / →</p>
          <a v-if="campus" href="https://www.sctcm120.cn/" target="_blank" rel="noopener noreferrer">院景来源 · 成都中医药大学附属医院 <I name="ExternalLink" :size="14"/></a>
        </template>
        <TodoPanel v-if="pop==='todos'" @open="jump"/>
      </div>
    </header>
    <button v-if="mobile" class="dr-veil" aria-label="关闭菜单" @click="closeMenus"></button>
    <aside class="desk-nav" :inert="compactMenu" :aria-hidden="compactMenu">
      <div class="nav-find">
        <button v-if="currentCompact" class="desk-tool" aria-label="搜索菜单" title="搜索菜单" @click="openMenu"><I name="Search"/></button>
        <label v-else class="desk-find"><I name="Search" :size="16"/><input ref="navSearch" v-model.trim="query" type="search" aria-label="搜索菜单" placeholder="搜索菜单" @keydown.enter.prevent="navs[0]?.rows[0] && go(navs[0].rows[0].key)"/></label>
      </div>
      <nav :aria-label="admin?'管理导航':'主导航'">
        <div v-if="favorites.length&&!query&&!currentCompact" class="desk-shortcuts">
          <button v-for="n in activeNodes(favorites)" :key="n.key" :title="n.label" @click="go(n.key)"><I name="Star" :size="12"/>{{ n.label }}</button>
        </div>
        <section v-for="g in navs" :key="g.title">
          <button v-if="!currentCompact" class="desk-group" :aria-expanded="!folded.includes(g.title)||!!query" @click="folded=swap(folded,g.title)">
            {{g.title}}<I :name="folded.includes(g.title)&&!query?'ChevronRight':'ChevronDown'" :size="14"/>
          </button>
          <template v-if="!folded.includes(g.title)||currentCompact||query">
            <div v-for="n of g.rows" :key="n.key" class="desk-link" :class="{here:n.key===current}">
              <RouterLink :title="n.label" :aria-label="n.label" :to="'/'+n.key" @click="closeMenus">
                <I :name="n.icon" :size="18"/><span>{{n.label}}</span>
                <small v-if="n.key==='cases'&&h.board.alertCount" aria-label="待处理医技提醒">{{h.board.alertCount}}</small>
                <small v-if="n.key==='queue'&&h.live.length">{{h.live.length}}</small>
              </RouterLink>
              <button v-if="!currentCompact" :aria-label="(favorites.includes(n.key)?'取消收藏':'收藏')+n.label" :aria-pressed="favorites.includes(n.key)" @click="favorite(n.key)"><I name="Star" :size="15"/></button>
            </div>
          </template>
        </section>
        <p v-if="!navs.length" class="nav-empty">没有匹配的功能</p>
      </nav>
      <footer>
        <button class="mobile-settings" @click="mobile=false;dropdown('settings')"><I name="Settings"/>工作台设置</button>
        <a href="/#/screen" target="_blank" rel="noopener noreferrer" title="候诊大屏" aria-label="候诊大屏"><I name="MonitorPlay"/><span>候诊大屏</span><I name="ArrowUpRight" :size="15" class="last"/></a>
        <button :aria-label="admin?'管理账号与退出':'账号与岗位菜单'" title="账号与退出" @click="mobile=false;h.show='identity'"><I name="LogOut"/><span>账号与退出</span></button>
        <div class="desk-sync" :class="{off:h.offline}" :title="h.offline?'连接中断':'教学环境 · '+showDates"><i></i><span>{{ h.offline?'连接中断':h.pending?'正在同步':'教学环境 · 已连接' }}</span></div>
      </footer>
    </aside>
    <div class="desk-area" :class="admin?'ops-body':'shell-main'" :inert="mobile">
      <TabRail :tabs="tabs" :current="current" label="工作标签" :latest="latest" @go="go" @pin="pin" @close="close" />
      <main ref="at" :aria-busy="h.pending">
        <p v-if="h.board.restrictedLabels?.length" class="warning" role="status">本岗位已停用以下操作　{{h.board.restrictedLabels.join('、')}}。如需处理，请联系管理员。</p>
        <p v-if="denied" role="alert" class="warning">{{denied}} <button class="link" @click="denied=''">知道了</button></p>
        <p v-if="h.offline" role="status" class="warning">数据暂未同步，正在重新连接。请核对结果后再提交。<button class="link" :disabled="h.pending" @click="h.pickDay(h.day)">重试</button></p>
        <template v-for="p in pages" :key="p.key">
          <KeepAlive v-if="!['assistant-config','guide'].includes(p.key)">
            <DeskPage v-if="p.key===current" :page="p" :jump="pendingJump?.key===p.key?pendingJump:undefined" @consumed="pendingJump=undefined"/>
          </KeepAlive>
          <DeskPage v-else-if="p.key===current" :page="p" />
        </template>
      </main>
    </div>
  </div>
</template>

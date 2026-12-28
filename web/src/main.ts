// Adapted from the upstream Vue/Pinia entry for 东软云医疗. Only the used Element Plus components are bundled.
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { createRouter, createWebHashHistory } from 'vue-router'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/overlay/style/css'
import 'element-plus/es/components/drawer/style/css'
import 'element-plus/es/components/message-box/style/css'
import 'element-plus/es/components/button/style/css'
import 'element-plus/es/components/input/style/css'
import './style.css'
import './css/staff-mobile.css'
import './css/patient-viewport.css'
import './patientViewport'
import './theme'
import './css/tokens.css'
import App from './App.vue'
import Icon from './Icon.vue'
import Shell from './Shell.vue'
import { portal } from './api'

if (location.pathname === '/' && location.hash.startsWith('#/patient')) location.replace('/patient')
const router = createRouter({
  history: createWebHashHistory(),
  // Patient shortcuts can sit below a long list of active appointments.
  // A new page starts at its heading. Back restores the previous reading position.
  scrollBehavior: portal === 'patient'
    ? (to, from, saved) => {
        if (to.path === from.path) return false
        return saved ?? { top: 0, left: 0 }
      }
    : undefined,
  routes: [
    { path: '/:page?', component: Shell },
    { path: '/screen', component: () => import('./views/Screen.vue') },
    { path: '/pay/:token', component: () => import('./views/MobilePayment.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
const app = createApp(App)
app.component('I', Icon)
app.use(createPinia()).use(router).mount('#app')
declare module 'vue' {
  export interface GlobalComponents {
    I: typeof Icon
  }
}

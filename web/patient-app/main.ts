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
import '../src/style.css'
import '../src/css/patient-viewport.css'
import '../src/patientViewport'
import '../src/theme'
import '../src/css/tokens.css'
import App from '../src/App.vue'
import Icon from '../src/Icon.vue'
import PatientClient from './PatientClient.vue'
import './android.css'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/:page(patient|records|guide|inbox|profile)', component: PatientClient },
    { path: '/:pathMatch(.*)*', redirect: '/patient' },
  ],
  scrollBehavior(to, from, saved) {
    return to.path === from.path ? false : saved ?? { top: 0, left: 0 }
  },
})
const app = createApp(App)
app.component('I', Icon)
app.use(createPinia()).use(router).mount('#app')

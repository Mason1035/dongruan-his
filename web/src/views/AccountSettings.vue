<script setup lang="ts">
import ThemeToggle from './ThemeToggle.vue' 
import { ref, onMounted } from 'vue'
import { useHis } from '../store'
import { api } from '../api'
import { problem, roles, success, confirm } from '../utils'
import { ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import PhoneSettings from './PhoneSettings.vue'
const props = defineProps<{ allow?:()=>Promise<boolean> }>()
async function logout() {
  if (props.allow && !(await props.allow())) return
  await h.logout()
  // Do not carry the previous user's guide destination into a new sign-in.
  if (router.currentRoute.value.path === '/guide') await router.replace('/')
}
const h = useHis(),
  router = useRouter(),
  a = h.board.actor,
  patient = a.role === 'PATIENT',
  own = a.ownerId === a.patientId
const changing = ref(false),
  original = ref(''),
  password = ref(''),
  busy = ref(false),
  invite = ref(''),
  code = ref('')
type Card = { id: number; name: string }
const family = ref<{ cards: Card[]; trustees: Card[] }>()
async function fetchCards() {
  family.value = await api('/account/family')
}
onMounted(() => {
  if (patient) fetchCards().catch(problem)
})
async function run(fn: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  try {
    await fn()
  } catch (e) {
    problem(e)
  } finally {
    busy.value = false
  }
}
function change() {
  run(async () => {
    const result = await api<{ code?: string }>('/account/password', {
      original: original.value,
      password: password.value,
    })
    original.value = password.value = ''
    if (patient && result.code) {
      h.busy = true
      try {
        await ElMessageBox.alert(
          '请单独保存更新后的恢复码 ' +
            result.code +
            ' 。原恢复码和家庭授权已失效。' +
            (h.hello?.demo ? '模拟手机号绑定已解除。' : ''),
          '密码已修改',
          {
            confirmButtonText: '已保存，重新登录',
            showClose: false,
            closeOnClickModal: false,
            closeOnPressEscape: false,
          },
        )
      } finally {
        h.busy = false
        await h.logout()
      }
    } else {
      success('密码已更改，请重新登录')
      await h.logout()
    }
  })
}
function select(card: number) {
  run(async () => {
    await h.switchCard(card)
    if (h.data) await router.replace('/patient')
  })
}
function bind() {
  run(async () => {
    await api('/account/link', { code: code.value })
    code.value = ''
    await fetchCards()
    success('家人已添加')
  })
}
function revoke(id: number, trustee = false) {
  run(async () => {
    if (!(await confirm('解除后将无法再使用该授权查看记录和办理就诊。', '解除家庭授权'))) return
    await api('/account/family/' + id + '?trustee=' + trustee, {}, 'DELETE')
    await fetchCards()
  })
}
</script>
<template>
  <div class="account-settings">
    <div class="row">
      <span class="avatar initial">{{ a.name.slice(0, 1) }}</span>
      <div>
        <h2>{{ a.name }}</h2>
        <span class="muted">{{
          patient ? '就诊卡 ' + a.patientId : roles[a.role] + ' · ' + a.account + ' · ' + a.unit
        }}</span>
      </div>
      <button class="link last" @click="logout"><I name="LogOut" :size="16" />退出登录</button>
    </div>
    <ThemeToggle />
    <template v-if="patient && family">
      <h3>就诊人</h3>
      <div class="row" v-for="c of family.cards" :key="c.id">
        <b>{{ c.name }} · {{ c.id }}</b
        ><small>{{ c.id === a.ownerId ? '本人' : '家人' }}</small>
        <span v-if="c.id === a.patientId" class="last muted">当前就诊人</span>
        <button v-else class="link last" :disabled="busy" @click="select(c.id)">切换就诊人</button>
        <button v-if="own && c.id !== a.ownerId" class="link danger" @click="revoke(c.id)">移除</button>
      </div>
      <template v-if="own">
        <details>
          <summary>添加家人或授权他人</summary>
          <p>请家人在自己的个人中心生成授权码。绑定后可代办挂号、缴费、退号及查看其就诊记录。</p>
          <form @submit.prevent="bind">
            <input required v-model.trim="code" placeholder="输入家人的一次性授权码" /><button
              class="secondary"
              :disabled="busy"
            >
              添加家人
            </button>
          </form>
          <p>把本人的授权码交给受信任的家人，代表允许对方访问上述信息。有效期 5 分钟，仅可用一次。</p>
          <button
            class="link"
            :disabled="busy"
            @click="
              run(async () => {
                invite = await api<string>('/account/invite', {})
              })
            "
          >
            生成我的授权码
          </button>
          <strong v-if="invite">{{ invite }}</strong>
        </details>
        <div class="row" v-for="c in family.trustees" :key="c.id">
          <span>已授权给 {{ c.name }} · {{ c.id }}</span
          ><button class="link danger last" @click="revoke(c.id, true)">撤销授权</button>
        </div>
      </template>
      <p v-else>请先切回本人就诊卡，再管理家庭授权和账号安全。</p>
    </template>
    <template v-if="!patient || own">
      <h3>账号安全</h3>
      <PhoneSettings v-if="patient && own && h.hello?.demo" />
      <button v-if="!changing" class="link" @click="changing = true">修改登录密码</button>
      <form v-else class="secrets" @submit.prevent="change">
        <p>
          保存后需重新登录。{{ patient ? '将撤回家庭授权并生成新的恢复码。' : ''
          }}{{ patient && h.hello?.demo ? '同时会解除模拟手机号绑定。' : '' }}
        </p>
        <input
          required
          v-model="original"
          type="password"
          autocomplete="current-password"
          placeholder="原密码或取卡码"
        />
        <input
          required
          v-model="password"
          type="password"
          autocomplete="new-password"
          placeholder="新密码，至少 10 位含数字及其他字符"
        />
        <button class="primary" :disabled="busy">更新密码</button>
      </form>
    </template>
  </div>
</template>
<style scoped>
.account-settings {
  display: grid;
  gap: 16px;
}
.account-settings .row {
  gap: 10px;
  flex-wrap: wrap;
}
.account-settings h3 {
  border-top: 1px solid var(--line);
  padding-top: 20px;
  font-size: 15px;
}
.account-settings p {
  color: var(--mid);
  line-height: 1.8;
  margin: 10px 0;
}
.account-settings summary {
  cursor: pointer;
  color: var(--teal);
  font-weight: 600;
}
.account-settings form {
  display: flex;
  gap: 10px;
}
.account-settings .secrets {
  display: grid;
}
.account-settings strong {
  display: block;
  font-size: 17px;
  word-break: break-all;
  letter-spacing: 0.7px;
  padding: 16px;
  background: var(--mint);
  color: var(--teal-dark);
  border-radius: 12px;
  margin: 10px 0;
}
.account-settings input {
  min-width: 0;
  flex: 1;
  width: 100%;
  border: 1px solid var(--line);
  padding: 10px;
  border-radius: 9px;
}
</style>

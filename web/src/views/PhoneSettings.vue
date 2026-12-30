<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'
import PhoneChallenge from './PhoneChallenge.vue'

type Status = { masked: string; binding: string }
const status = ref<Status>(),
  mode = ref<'bind' | 'unbind'>(),
  password = ref(''),
  confirmed = ref(false),
  challenge = ref<InstanceType<typeof PhoneChallenge>>(),
  busy = ref(false),
  notice = ref(''),
  error = ref('')
function edit(target?: typeof mode.value) {
  mode.value = target
  confirmed.value = false
  password.value = error.value = notice.value = ''
}
async function load() {
  error.value = ''
  try {
    status.value = await api<Status>('/account/phone')
  } catch (e) {
    error.value = (e as Error).message
  }
}
onMounted(load)
async function save() {
  if (busy.value || !mode.value || !status.value) return
  busy.value = true
  error.value = ''
  try {
    const unlink = mode.value === 'unbind'
    status.value = await api<Status>('/account/phone/' + mode.value, {
      ...(unlink ? {} : challenge.value!.credentials()),
      password: password.value,
      binding: status.value.binding,
      confirmed: confirmed.value,
    })
    edit()
    notice.value = unlink ? '已解绑，原手机号不能再用于登录或找回密码。' : '已绑定，可用该手机号和就诊卡密码登录。'
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section aria-label="绑定手机号" class="phone-settings">
    <div class="row">
      <b>绑定手机号</b>
      <span v-if="status">{{ status.masked || '未绑定' }}</span>
      <div v-if="status && !mode" class="last row">
        <button type="button" class="link" @click="edit('bind')">
          {{ status.masked ? '重新绑定' : '绑定手机号' }}
        </button>
        <button v-if="status.masked" type="button" class="link danger" @click="edit('unbind')">解绑</button>
      </div>
    </div>
    <p>绑定后可用手机号和就诊卡密码登录，也可跨设备找回密码。核验码不能登录。</p>
    <p>绑定或更换号码前，请到服务窗口核验本人身份并领取绑号核验码。仅使用虚构号码。</p>
    <form v-if="mode" @submit.prevent="save">
      <PhoneChallenge
        v-if="mode === 'bind'"
        ref="challenge"
        purpose="bind"
        :disabled="busy"
        @clear="error = ''"
      />
      <label>
        本人就诊卡密码
        <input
          v-model="password"
          type="password"
          required
          :disabled="busy"
          autocomplete="current-password"
          maxlength="72"
          placeholder="请输入密码或窗口取卡码"
        />
      </label>
      <label class="phone-consent">
        <input type="checkbox" required v-model="confirmed" :disabled="busy" />
        {{ mode === 'bind' ? '确认将此模拟手机号绑定到本人就诊卡。' : '确认解除本人的模拟手机号绑定。' }}
        其他登录会话将退出。
      </label>
      <div class="row">
        <button type="submit" class="primary" :disabled="busy">
          {{ busy ? '请稍候…' : mode === 'bind' ? '确认绑定' : '确认解绑' }}
        </button>
        <button type="button" class="link" :disabled="busy" @click="edit()">取消</button>
      </div>
    </form>
    <p v-if="notice" class="phone-ok" role="status">{{ notice }}</p>
    <p v-if="error" class="phone-error" role="alert">
      {{ error }} <button v-if="!status" type="button" class="link" @click="load">重新加载</button>
    </p>
  </section>
</template>
<style scoped>
.phone-settings {
  min-width: 0;
}
.phone-settings .row {
  gap: 12px;
  flex-wrap: wrap;
}
.phone-settings p {
  color: var(--mid);
  margin: 6px 0;
}
.phone-settings form,
.phone-settings label {
  display: grid;
  gap: 8px;
}
.phone-settings form {
  max-width: 420px;
  gap: 16px;
  margin-top: 14px;
}
.phone-settings .phone-consent {
  display: flex;
  align-items: flex-start;
}
.phone-settings input[type='checkbox'] {
  width: 18px;
  height: 18px;
  margin: 2px 0;
  flex-shrink: 0;
  accent-color: var(--teal);
}
.phone-settings input[type='password'] {
  min-height: 45px;
  border-radius: 9px;
  border: 1px solid var(--night-edge, #cedbe0);
  padding: 0 12px;
  font-size: 16px;
  min-width: 0;
}
.phone-settings input:focus-visible {
  outline: 2px solid var(--teal);
}
.phone-settings button {
  min-height: 44px;
}
.phone-settings .phone-ok {
  color: var(--teal-dark);
}
.phone-settings .phone-error {
  color: var(--red);
}
</style>

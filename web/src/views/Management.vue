<script setup lang="ts">
import EditorDialog from '../desk/EditorDialog.vue'
import { onDeactivated, onActivated } from 'vue'
import { computed, ref, watch } from 'vue'
import { api } from '../api'
import { useHis } from '../store'
import { channels } from '../payments'
import type { Role, ServiceItem } from '../types'
import { addDay, roles, kinds, money, csv, problem, success, confirm } from '../utils'
import ActivityChart from './ActivityChart.vue'

interface Staff {
  account: string
  name: string
  role: Role
  doctorId: number | null
  unit: string
  enabled: number
  revision: number
}
interface Department {
  id: number
  name: string
}
interface Clinician extends Department {
  department: number
  title: string
  room: string
  fee: number
}
interface Article {
  id: number
  title: string
  keywords: string
  body: string
  enabled: boolean
}
type Catalog = 'service' | 'doctor' | 'department'
interface Directory {
  services: ServiceItem[]
  states: { kind: Catalog; id: number; archived: boolean; revision: number }[]
  staff?: Staff[]
  departments: Department[]
  doctors: Clinician[]
  articles: Article[]
  audit?: { id: number; actor: string; action: string; time: string }[]
  load: { name: string; total: number; waiting: number; done: number }[]
  channels: { name: keyof typeof channels; amount: number; total: number }[]
  units: Partial<Record<Role, string>>
}
const props = defineProps<{ section: string }>()
const h = useHis(),
  data = ref<Directory>(),
  q = ref(''),
  error = ref(''),
  saving = ref(false)
const mode = ref<'staff' | 'doctor' | 'department' | 'article' | 'service' | 'settings'>()
const titles = {
  staff: '工号与授权',
  doctor: '出诊医生',
  department: '门诊科室',
  article: '导诊条目',
  service: '收费项目',
  settings: '服务设置',
}
const options: Role[] = ['REG', 'DOCTOR', 'NURSE', 'CHECK', 'LAB', 'TREAT', 'PHARMACY', 'MANAGER']
const staff = ref({
  account: '',
  name: '',
  role: 'REG' as Role,
  password: '',
  doctorId: null as number | null,
  enabled: true,
  revision: 0,
})
const dept = ref<Department>({ id: 0, name: '' })
const doctor = ref<Clinician>({ id: 0, name: '', title: '', department: 1, room: '', fee: 0 })
const service = ref<ServiceItem>({ id: 0, name: '', kind: 'LAB', price: 0, destination: '' })
const article = ref<Article>({ id: 0, title: '', keywords: '', body: '', enabled: true })
const settings = ref({ notice: '', hotline: '' })
const savingError = ref('')
let serial = 0, inactive=false
onDeactivated(()=>{inactive=true; serial++})
onActivated(()=>{if(inactive){inactive=false; void load()}})
async function load() {
  if(inactive) return
  const n = ++serial
  try {
    const next = await api<Directory>('/admin/directory?day=' + h.day)
    if (serial !== n) return
    data.value = next
    error.value = ''
  } catch (e) {
    if (serial === n) error.value = (e as Error).message
  }
}
watch(
  () => h.day,
  () => {
    data.value = undefined
    void load()
  },
  { immediate: true },
)
watch(
  () => h.data,
  () => {
    if (props.section === 'operations' && h.data) void load()
  },
)
watch(mode, () => {
  savingError.value = ''
})
function configure() {
  const { notice, hotline } = h.board.settings
  settings.value = { notice: notice || '', hotline: hotline || '' }
  mode.value = 'settings'
}
function department(value: Department = { id: 0, name: '' }) {
  dept.value = { ...value }
  mode.value = 'department'
}
function employee(s?: Staff) {
  staff.value = s
    ? { ...s, enabled: !!s.enabled, password: '' }
    : { account: '', name: '', role: 'REG', password: '', doctorId: null, enabled: true, revision: 0 }
  mode.value = 'staff'
}
function state(kind: Catalog, id: number) {
  return data.value?.states.find((s) => s.kind === kind && s.id === id) || { archived: false, revision: 0 }
}
const activeDepartments = computed(
  () => data.value?.departments.filter((d) => !state('department', d.id).archived) || [],
)
const target = computed(() => {
  const kind = mode.value
  if (kind !== 'department' && kind !== 'service' && kind !== 'doctor') return
  const row = { doctor: doctor.value, department: dept.value, service: service.value }[kind]
  if (!row.id) return
  const name = (
    kind === 'department'
      ? data.value?.departments
      : kind === 'doctor'
        ? data.value?.doctors
        : data.value?.services
  )?.find((x) => x.id === row.id)?.name
  return name ? { kind, id: row.id, name, ...state(kind, row.id) } : undefined
})
const effects = {
  department: '停用后不能再向该科室添加医生，已有记录保留。',
  doctor: '停用后从挂号和排班列表移除，保留原排班与工号。停用账号请在工号管理中操作。',
  service: '停用后医生无法新开此项目，已完成的报告和账单会保留。',
}
async function toggleStatus() {
  const current = target.value
  if (!current || saving.value) return
  const { id, kind, name, archived, revision } = current
  const label = archived ? '恢复' : '停用'
  const note = archived ? '将按原有设置恢复使用。' : effects[kind]
  if (!(await confirm('「' + name + '」' + note, label + titles[kind], '确认' + label))) return
  saving.value = true
  savingError.value = ''
  try {
    await api('/admin/archive', { id, kind, archived: !archived, revision }, 'PUT')
    mode.value = undefined
    success(name + '已' + label)
    await Promise.all([load(), h.refresh()])
  } catch (e) {
    savingError.value = (e as Error).message
  } finally {
    saving.value = false
  }
}
function clinician(d?: Clinician) {
  doctor.value = d
    ? { ...d, fee: d.fee / 100 }
    : {
        id: 0,
        name: '',
        title: '主治医师',
        department: activeDepartments.value[0]?.id ?? 0,
        room: '3F · ',
        fee: 18,
      }
  mode.value = 'doctor'
}
function tariff(s?: ServiceItem) {
  service.value = s
    ? { ...s, price: s.price / 100 }
    : { id: 0, name: '', kind: 'LAB', price: 20, destination: '2F · 检验区' }
  mode.value = 'service'
}
function guide(a?: Article) {
  article.value = a ? { ...a } : { id: 0, title: '', keywords: '', body: '', enabled: true }
  mode.value = 'article'
}
const bound = computed(() => data.value?.doctors.find((d) => d.id === staff.value.doctorId))
function unit(id: number) {
  return data.value?.departments.find((d) => d.id === id)?.name
}
async function save() {
  const key = mode.value
  if (!key || saving.value || target.value?.archived) return
  saving.value = true
  try {
    const s = staff.value
    const body = {
      staff: {
        ...s,
        doctorId: s.role === 'DOCTOR' ? s.doctorId : null,
        name: s.role === 'DOCTOR' ? bound.value?.name : s.name,
      },
      department: dept.value,
      doctor: { ...doctor.value, fee: Math.round(doctor.value.fee * 100) },
      service: { ...service.value, price: Math.round(service.value.price * 100) },
      article: article.value,
      settings: settings.value,
    }[key]
    await api('/admin/' + key, body, 'PUT')
    mode.value = undefined
    staff.value.password = ''
    success(titles[key] + '已更新')
    await Promise.all([load(), h.refresh()])
  } catch (e) {
    savingError.value = (e as Error).message
  } finally {
    saving.value = false
  }
}
const matches = (...values: unknown[]) =>
  values.join(' ').toLowerCase().includes(q.value.trim().toLowerCase())
const accounts = computed(() =>
  data.value?.staff?.filter((s) => matches(s.name, s.account, roles[s.role], s.unit)),
)
const totals = computed(() =>
  data.value!.load.reduce(
    (a, d) => ({ total: a.total + d.total, waiting: a.waiting + d.waiting, done: a.done + d.done }),
    { total: 0, waiting: 0, done: 0 },
  ),
)
const sum = computed(() => data.value!.channels.reduce((total, c) => total + c.amount, 0))
const trend = computed(() =>
  Array.from({ length: 28 }, (_, i) => {
    const day = addDay(h.day, i - 27),
      t = h.board.trend?.find((r) => r.visitDay === day)
    return { day, arrived: t?.visits || 0, done: t?.completed || 0 }
  }),
)
function report() {
  const d = data.value!
  csv('门诊运营-' + h.day, [
    ['日期', '科室', '有效挂号', '候诊', '结诊'],
    ...d.load.map((r) => [h.day, r.name, r.total, r.waiting, r.done]),
    [],
    ['渠道', '笔数', '净收款（元）'],
    ...d.channels.map((c) => [channels[c.name] || c.name, c.total, (c.amount / 100).toFixed(2)]),
  ])
}
</script>
<template>
  <div class="manage">
    <p class="warning" v-if="error">{{ error }} <button class="link" @click="load">重试</button></p>
    <div class="empty panel" v-if="!data && !error">正在读取数据…</div>
    <template v-if="data">
      <template v-if="section === 'operations'">
        <div class="row ops-toolbar">
          <h2>门诊运行情况</h2>
          <RouterLink class="link" to="/insights"><I name="Activity" :size="16" />查看七日趋势</RouterLink>
          <button class="secondary last" @click="report"><I name="Download" :size="15" />导出日报</button>
        </div>
        <section class="metrics">
          <div>
            <span><I name="CalendarDays" :size="17" />有效挂号</span><b>{{ totals.total }}</b>
          </div>
          <div>
            <span><I name="Clock3" :size="17" />候诊中</span><b>{{ totals.waiting }}</b>
          </div>
          <div>
            <span><I name="CheckCircle2" :size="17" />已结诊</span><b>{{ totals.done }}</b>
          </div>
          <div>
            <span><I name="Wallet" :size="17" />当日净收款</span><b>{{ money(sum) }}</b>
          </div>
        </section>
        <div class="analytics">
          <ActivityChart :series="trend" />
          <section class="panel pad">
            <h2>收款渠道</h2>
            <div class="amount" v-for="c of data.channels" :key="c.name">
              <span
                >{{ channels[c.name] || c.name }} <small>{{ c.total }} 笔</small></span
              >
              <b>{{ money(c.amount) }}</b>
            </div>
            <p v-if="!data.channels.length" class="muted">当天暂无收款</p>
            <p class="caption">收款与退款按入账日期合计，已扣除退款。</p>
          </section>
        </div>
        <section class="panel pad">
          <h2>各科室接诊进度</h2>
          <div class="load-row load-head">
            <span>科室</span><span>结诊比例</span><span>有效挂号</span><span>候诊</span><span>已结诊</span>
          </div>
          <div v-for="r in data.load" :key="r.name" class="load-row">
            <b>{{ r.name }}</b>
            <div class="progress">
              <i :style="{ width: (r.total ? (r.done * 100) / r.total : 0) + '%' }" />
            </div>
            <span>{{ r.total }}</span
            ><span>{{ r.waiting }}</span
            ><span>{{ r.done }}</span>
          </div>
        </section>
      </template>
      <template v-else-if="section === 'settings'">
        <section class="panel pad">
          <h2>患者服务大厅</h2>
          <div class="amount">
            <span>就诊公告</span><b>{{ h.board.settings.notice || '暂未发布' }}</b>
          </div>
          <div class="amount">
            <span>服务电话</span><b>{{ h.board.settings.hotline || '暂未设置' }}</b>
          </div>
          <button class="primary" @click="configure()">编辑并发布</button>
        </section>
      </template>
      <template v-else>
        <section class="panel pad" v-if="section === 'directory'">
          <div class="row">
            <h2>门诊科室</h2>
            <button class="link last" @click="department()"><I name="Plus" />新增科室</button>
          </div>
          <div class="units">
            <button v-for="d in data.departments" :key="d.id" @click="department(d)">
              {{ d.name }}<span class="paused" v-if="state('department', d.id).archived">已停用</span
              ><I name="ChevronRight" :size="14" />
            </button>
          </div>
        </section>
        <section class="panel pad">
          <div class="manage-actions">
            <label class="finder"
              ><I name="Search" /><input
                type="search"
                v-model="q"
                aria-label="搜索列表"
                placeholder="输入关键词筛选"
            /></label>
            <button v-if="section === 'staff'" class="primary last" @click="employee()">
              <I name="Plus" />开通工号
            </button>
            <button
              v-if="section === 'directory'"
              class="primary last"
              :disabled="!activeDepartments.length"
              @click="clinician()"
            >
              <I name="Plus" />新增医生
            </button>
            <button v-if="section === 'tariff'" class="primary last" @click="tariff()">
              <I name="Plus" />新增项目
            </button>
            <button v-if="section === 'knowledge'" class="primary last" @click="guide()">
              <I name="Plus" />新增条目
            </button>
            <button
              v-if="['security', 'tariff', 'directory'].includes(section)"
              class="secondary"
              :class="{ last: section === 'security' }"
              @click="load"
            >
              <I name="RefreshCw" />刷新
            </button>
          </div>
          <div class="manage-scroll">
            <table v-if="section === 'staff'">
              <thead>
                <tr>
                  <th>工号</th>
                  <th>姓名</th>
                  <th>岗位权限</th>
                  <th>所属部门</th>
                  <th>状态</th>
                  <th>管理</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="s in accounts" :key="s.account">
                  <td>
                    <b>{{ s.account }}</b>
                  </td>
                  <td>{{ s.name }}</td>
                  <td>{{ roles[s.role] }}</td>
                  <td>{{ s.unit }}</td>
                  <td>
                    <span :class="s.enabled ? 'active-account' : 'danger'">{{
                      s.enabled ? '正常' : '已停用'
                    }}</span>
                  </td>
                  <td>
                    <button v-if="s.role !== 'ADMIN'" class="link" @click="employee(s)">编辑授权</button
                    ><span v-else class="muted">系统保留</span>
                  </td>
                </tr>
              </tbody>
            </table>
            <table v-if="section === 'directory'">
              <thead>
                <tr>
                  <th>医师</th>
                  <th>科室</th>
                  <th>职称</th>
                  <th>诊室</th>
                  <th>挂号费</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="d in data.doctors.filter((r) =>
                    matches(r.name, r.title, unit(r.department), r.room),
                  )"
                  :key="d.id"
                >
                  <td>
                    {{ d.name }} <span class="paused" v-if="state('doctor', d.id).archived">已停用</span>
                  </td>
                  <td>{{ unit(d.department) }}</td>
                  <td>{{ d.title }}</td>
                  <td>{{ d.room }}</td>
                  <td>{{ money(d.fee) }}</td>
                  <td>
                    <button class="link" @click="clinician(d)">
                      {{ state('doctor', d.id).archived ? '恢复' : '管理' }}
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
            <table v-if="section === 'tariff'">
              <thead>
                <tr>
                  <th>项目名称</th>
                  <th>类别</th>
                  <th>执行地点</th>
                  <th>单价</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="s in data.services.filter((r) => matches(r.name, kinds[r.kind], r.destination))"
                  :key="s.id"
                >
                  <td>
                    {{ s.name }} <span class="paused" v-if="state('service', s.id).archived">已停用</span>
                  </td>
                  <td>{{ kinds[s.kind] }}</td>
                  <td>{{ s.destination }}</td>
                  <td>{{ money(s.price) }}</td>
                  <td>
                    <button class="link" @click="tariff(s)">
                      {{ state('service', s.id).archived ? '恢复' : '管理' }}
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
            <table v-if="section === 'security'">
              <thead>
                <tr>
                  <th>时间</th>
                  <th>操作账号</th>
                  <th>登录与管理操作 · 最近 200 条</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="e in data.audit?.filter((r) => matches(r.time, r.actor, r.action))" :key="e.id">
                  <td>{{ e.time.replace('T', ' ') }}</td>
                  <td>{{ e.actor }}</td>
                  <td>{{ e.action }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p class="caption" v-if="section === 'staff'">
            医生须绑定同名出诊档案，工号与医生一一对应。修改权限或密码后，原有登录失效。
          </p>
          <template v-if="section === 'knowledge'">
            <p class="caption">
              发布后仅供云医助手在本地检索。请只录入院内流程与导览信息，避免个人资料和诊疗建议。
              <RouterLink v-if="h.role === 'ADMIN'" class="link" to="/assistant-config">管理长文档与 DeepSeek 设置</RouterLink>
            </p>
            <div
              class="guide-item"
              v-for="a in data.articles.filter((r) => matches(r.title, r.body, r.keywords))"
              :key="a.id"
            >
              <div class="row">
                <h2>{{ a.title }}</h2>
                <small>{{ a.enabled ? '已发布' : '已停用' }}</small
                ><button class="link last" @click="guide(a)">编辑</button>
              </div>
              <p>{{ a.body }}</p>
              <small>{{ a.keywords }}</small>
            </div>
            <p class="empty" v-if="!data.articles.length">暂无自定义条目，助手正在使用内置服务手册。</p>
          </template>
        </section>
      </template>
    </template>
    <EditorDialog :scope="section" :saving="saving" v-slot="{ close }"
      :model-value="!!mode"
      :title="mode ? titles[mode] : ''"
      width="510"
      @close="mode = undefined"
    >
      <form class="manage-form" @submit.prevent="save">
        <template v-if="mode === 'staff'">
          <label
            >工号<input
              required
              maxlength="24"
              v-model="staff.account"
              :disabled="!!staff.revision"
              placeholder="例如 R002"
          /></label>
          <label
            >岗位<select v-model="staff.role">
              <option v-for="r in options" :key="r" :value="r">{{ roles[r] }}</option>
            </select></label
          >
          <label v-if="staff.role === 'DOCTOR'"
            >绑定出诊医生<select required v-model.number="staff.doctorId">
              <option :value="null" disabled>请选择医生</option>
              <option v-for="d of data?.doctors" :value="d.id" :key="d.id">
                {{ d.name }} · {{ unit(d.department) }}
              </option>
            </select></label
          >
          <label v-else>员工姓名<input v-model.trim="staff.name" required maxlength="20" /></label>
          <span
            >所属部门　{{
              staff.role === 'DOCTOR' ? (bound ? unit(bound.department) : '待绑定') : data?.units[staff.role]
            }}</span
          >
          <label
            >{{ staff.revision ? '重置密码，留空保留原密码' : '初始密码'
            }}<input
              type="password"
              v-model="staff.password"
              :required="!staff.revision"
              autocomplete="new-password"
              placeholder="至少 10 位，含数字及其他字符"
          /></label>
          <label class="row"><input type="checkbox" v-model="staff.enabled" />启用账号</label>
        </template>
        <fieldset
          v-if="mode === 'department' || mode === 'doctor' || mode === 'service'"
          class="directory-fields"
          :disabled="saving || target?.archived"
        >
          <label v-if="mode === 'department'"
            >科室名称<input required v-model.trim="dept.name" maxlength="32"
          /></label>
          <template v-if="mode === 'doctor'">
            <label
              >姓名<input required :disabled="!!doctor.id" v-model.trim="doctor.name" maxlength="20"
            /></label>
            <label
              >所属科室<select required v-model.number="doctor.department">
                <option
                  v-for="d in data?.departments"
                  :key="d.id"
                  :value="d.id"
                  :disabled="state('department', d.id).archived"
                >
                  {{ d.name }}{{ state('department', d.id).archived ? '（已停用）' : '' }}
                </option>
              </select></label
            >
            <label>职称<input required v-model.trim="doctor.title" /></label>
            <label>诊室<input required v-model.trim="doctor.room" placeholder="3F · 301" /></label>
            <label
              >挂号费（元）<input
                type="number"
                min=".01"
                max="10000"
                step=".01"
                v-model.number="doctor.fee"
                required
            /></label>
          </template>
          <template v-if="mode === 'service'">
            <label>项目名称<input v-model.trim="service.name" required /></label>
            <label
              >执行类型<select v-model="service.kind" :disabled="!!service.id">
                <option value="LAB">检验</option>
                <option value="TREAT">处置</option>
                <option value="CHECK">检查</option>
              </select></label
            >
            <label>地点<input v-model.trim="service.destination" required /></label>
            <label
              >单价（元）<input
                type="number"
                min=".01"
                max="10000"
                step=".01"
                required
                v-model.number="service.price"
            /></label>
          </template>
        </fieldset>
        <div v-if="target" class="status-box">
          <strong>{{ target.archived ? '已停用' : '使用中' }}</strong>
          <p>{{ target.archived ? '恢复后可重新使用原有设置。' : effects[target.kind] }}</p>
          <button
            class="link"
            type="button"
            :class="{ danger: !target.archived }"
            :disabled="saving"
            @click="toggleStatus"
          >
            {{ target.archived ? '恢复' : '停用' }}{{ titles[target.kind] }}
          </button>
        </div>
        <template v-if="mode === 'article'">
          <label>标题<input required v-model.trim="article.title" maxlength="50" /></label>
          <label
            >关键词<input
              required
              v-model.trim="article.keywords"
              maxlength="120"
              placeholder="多个关键词用空格分开"
          /></label>
          <label
            >内容<textarea required v-model.trim="article.body" maxlength="500" rows="5"></textarea>
          </label>
          <label class="row"><input type="checkbox" v-model="article.enabled" />发布条目</label>
        </template>
        <template v-if="mode === 'settings'">
          <label>就诊公告<textarea v-model.trim="settings.notice" rows="4" maxlength="220"></textarea></label>
          <label>服务电话<input v-model.trim="settings.hotline" maxlength="40" /></label>
        </template>
        <p class="danger" v-if="savingError" role="alert">{{ savingError }}</p>
        <div class="row">
          <button class="secondary last" type="button" @click="close">取消</button
          ><button class="primary" v-if="!target?.archived" :disabled="saving">保存</button>
        </div>
      </form>
    </EditorDialog>
  </div>
</template>
<style scoped>
.manage {
  display: grid;
  gap: 16px;
  grid-template-columns: minmax(0, 1fr);
  line-height: 1.6;
}
.manage h2 {
  font-weight: 640;
  font-size: 17px;
}
.ops-toolbar {
  padding: 12px 16px; border: 1px solid var(--line); background:var(--surface);
  border-radius: var(--radius) var(--radius) 0 0; gap: 8px 16px; flex-wrap: wrap;
}
.ops-toolbar h2 {margin:0}
.metrics {
  display:grid; grid-template-columns:repeat(4,minmax(0,1fr));
  border:1px solid var(--line);border-top:none;border-radius:0 0 var(--radius) var(--radius);
  background:var(--surface);padding:16px 0; margin-top:-16px;
}
.metrics > div {padding:0 clamp(12px,1.6vw,32px); display:grid; gap:4px; min-width:0}
.metrics > div + div {border-left:1px solid var(--line)}
.metrics span {font-size:14px; color:var(--mid); display:flex;align-items:center;gap:8px}
.metrics span svg {color:var(--action)}
.metrics > div:nth-child(2) svg {color:var(--night-copy-amber,#b45309)}
.metrics > div:nth-child(n + 3) svg, .metrics > div:last-child b {color:var(--good)}
.metrics b {color:var(--ink);font-size:clamp(20px,2vw,28px);line-height:1.3;font-variant-numeric:tabular-nums;font-weight:600;overflow-wrap:anywhere}
@media(max-width:620px) {
  .ops-toolbar{padding:10px 12px}
  .metrics b{font-size:clamp(17px,5vw,22px)}
}
.pad {
  padding: 16px 20px;
  min-width: 0;
}
.analytics {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(290px, 1fr);
  gap: 16px;
}
.amount {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  border-bottom: 1px solid var(--hair);
  padding: 18px 0;
}
.amount span {
  flex-shrink: 0;
}
.amount b {
  overflow-wrap: anywhere;
  text-align: right;
  font-size: 16px;
  font-weight: 590;
}
.amount small,
.caption,
.guide-item small {
  color: var(--mid);
  font-size: 13px;
  font-weight: 400;
}
.amount small {
  margin-left: 6px;
}
.amount + .primary,
.caption {
  margin-top: 20px;
}
.load-row {
  display: grid;
  grid-template-columns: minmax(82px, 1.1fr) 3fr repeat(3, 1fr);
  gap: 18px;
  align-items: center;
  padding: 12px 0;
  border-bottom: 1px solid var(--hair);
  font-variant-numeric: tabular-nums;
}
.load-row > :nth-child(n + 3) {
  text-align: right;
}
.load-head {
  color: var(--mid);
  font-size: 13px;
  margin-top: 9px;
}
.progress {
  height: 7px;
  background: var(--night-tint-blue, #eaf2f7);
  border-radius: 10px;
}
.progress i {
  display: block;
  background: #198e88;
  border-radius: 10px;
  height: 100%;
}
.guide-item {
  border-top: 1px solid var(--line);
  margin-top: 18px;
  padding-top: 18px;
  overflow-wrap: anywhere;
}
.guide-item p {
  margin: 10px 0;
}
.manage-actions,
.units {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.manage-actions {
  margin-bottom: 20px;
}
.units {
  margin-top: 12px;
}
.units button {
  display: flex;
  align-items: center;
  gap: 12px;
  background: var(--night-well, #f2f6f9);
  padding: 9px 14px;
  border-radius: 8px;
}
.manage-scroll {
  overflow: auto;
}
.manage table {
  width: 100%;
  border-collapse: collapse;
  white-space: nowrap;
}
.manage :is(th, td) {
  height: 51px;
  text-align: left;
  border-bottom: 1px solid var(--hair);
  padding: 10px 13px;
}
.manage th {
  background: var(--night-well, #f2f6fa);
  color: var(--night-copy, #586e84);
  font-size: 13px;
  height: 44px;
  font-weight: 550;
}
.manage tr:hover td {
  background: var(--night-well, #f9fbfc);
}
.active-account {
  color: var(--night-copy-mint, #08785c);
}
.active-account:before {
  content: '';
  display: inline-block;
  margin-right: 6px;
  width: 6px;
  aspect-ratio: 1;
  background: #1aab80;
  border-radius: 50%;
}
.directory-fields {
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
.paused {
  padding: 3px 6px;
  margin-left: 4px;
  border-radius: 5px;
  font-size: 12px;
  background: var(--night-tint-amber, #fcead9);
  color: var(--night-copy-amber, #8f4512);
}
.status-box {
  display: grid;
  grid-template-columns: 1fr auto;
  column-gap: 12px;
  padding: 12px;
  border-radius: 10px;
  background: var(--night-well, #f3f7fa);
  align-items: center;
}
.status-box strong {
  font-size: 14px;
}
.status-box p {
  grid-column: 1/-1;
  color: var(--mid);
  line-height: 1.6;
  font-size: 13px;
  margin: 4px 0 0;
}
.status-box button {
  grid-column: 2;
  grid-row: 1;
  min-height: 40px;
}
.status-box .danger {
  color: var(--night-copy-red, #ad383d);
}
.manage-form,
.directory-fields {
  display: grid;
  gap: 15px;
}
.manage-form label:not(.row) {
  display: grid;
  gap: 7px;
  color: var(--ink);
  font-weight: 550;
}
.manage-form :is(select, input:not([type='checkbox']), textarea) {
  border: 1px solid var(--night-edge, #cfdae2);
  padding: 10px 13px;
  width: 100%;
  border-radius: 8px;
  background: var(--night-surface, white);
  font-weight: 400;
}
.manage-form input:disabled {
  background: var(--night-tint-blue, #f1f5f7);
}
@media (max-width: 1080px) {
  .analytics {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 710px) {
  .manage {
    gap: 14px;
  }
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    row-gap: 16px;
  }
  .metrics > div:nth-child(3) {
    border-left: 0;
  }
  .pad {
    padding: 16px;
  }
  .load-row {
    grid-template-columns: minmax(80px, 1fr) 66px 40px 50px;
    gap: 6px;
    font-size: 12px;
  }
  .load-row > :nth-child(2) {
    display: none;
  }
  .manage-actions .finder {
    min-width: 150px;
    flex: 1;
  }
}
</style>

<script setup lang="ts">
import { usePatientBack } from "../patientBack"
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import { api } from '../api'
import { useHis } from '../store'
import { confirm, money, problem, success, ticket } from '../utils'
import { dateText, slotText, type Choice, type ScheduleDay, type Availability } from '../appointments'
import DoctorPreference from './clinical/DoctorPreference.vue'
import { readIdentity } from '../identity'
import RegistrationIdentity from './RegistrationIdentity.vue'
import SmartTriage from './SmartTriage.vue'
import PatientTextSize from './PatientTextSize.vue'
import { saveGuestSlot, type GuestSlot } from '../guestSlot'

const props = defineProps<{ guest?: boolean; initial?: GuestSlot }>()
const emit = defineEmits<{ close: []; login: [choice: Choice] }>()
const h = useHis()
const patient = props.guest || h.role === 'PATIENT'
const profile = h.data?.profile
const previous = h.rescheduleVisit
const flowTitle = previous ? '改约时间' : !patient ? '窗口挂号' : props.guest ? '查号源' : '预约挂号'
const realName = ref(profile?.realName || ''),
  idNumber = ref('')
const repeat = ref(false),
  card = ref('')
watch(repeat, () => { idNumber.value = '' })
const week = ref<ScheduleDay[]>([])
const day = ref(props.initial?.day || h.focusDay || h.today)
const doctorId = ref(props.initial?.doctorId || h.focusDoctor)
const slot = ref(props.initial?.slot || h.focusSlot)
const finding = ref(false)
function chooseDepartment(name:string){
  clearSearch()
  dept.value=name
  finding.value=false
  void nextTick(()=> {
    const first = scroll.value?.querySelector<HTMLElement>('.first-slot, .book-doctor')
    first?.focus({preventScroll:true})
    first?.scrollIntoView({block:'center',behavior:'instant'})
  })
}
function showFinder(on:boolean) {
  finding.value=on
  top()
  if(!on) void nextTick(()=>scroll.value?.querySelector<HTMLButtonElement>('.find-dept')?.focus({preventScroll:true}))
}
const search = ref(''),
  dept = ref(''),
  onlyFree = ref(false)
const loading = ref(false),
  submitting = ref(false),
  warning = ref('')
const doctors = computed(() => week.value.find((x) => x.day === day.value)?.doctors || [])
const selected = computed(() => doctors.value.find((d) => d.id === doctorId.value))
const departments = computed(() => [...new Set(doctors.value.map((d) => d.department))])
const scroll = ref<HTMLElement>()
const cards = ref<{ id: number; name: string }[]>([])
const activeCard = ref(profile?.id)
const dayLabel = (d: string, i: number) => ['今天', '明天', '后天'][i] || dateText(d).split(' ')[1]
const hasSlot = computed(() => selected.value?.slots.some((s) => s.code === slot.value && s.remaining > 0))
function currentSlot(code: string) {
  return previous?.doctorId === doctorId.value && previous.visitDay === day.value && previous.slotCode === code
}
const difference = computed(() => previous && selected.value ? selected.value.fee - previous.registrationFee : 0)
const priceNote = computed(() => difference.value > 0 ? '需补 ' + money(difference.value) : difference.value < 0 ? '原路退回 ' + money(-difference.value) : '费用不变')
const waitHere = computed(() => h.data?.waitlist?.find(w => w.day===day.value && w.doctorId===doctorId.value && ['WAITING','OFFERED'].includes(w.state)))
function canWait(s: import('../appointments').Slot) {
  return patient && !props.guest && !previous && !booked.value && !selected.value?.suspended &&
    !waitHere.value && !s.elapsed && !s.remaining && s.offered && s.code !== 'WALK_IN'
}
async function requestWait(code: string) {
  const d = selected.value
  if (!d || submitting.value || !profile) return
  const request = { doctorId: d.id, day: day.value, slot: code }
  if (!(await confirm(profile.realName+' · '+d.name+' · '+dateText(day.value)+' '+slotText(code)+
    '\n加入候补无需缴费。有号后会在患者首页通知您，最多保留 ' + (h.data?.parameters?.HOLD_MINUTES||10) + ' 分钟，最晚到开诊前。请及时查看。',
    '确认候补','加入候补'))) return
  submitting.value = true
  const ok = await h.act('/appointments/waitlist',request,'已加入候补，进度可在首页查看')
  submitting.value = false
  if (ok) close()
  else await refresh()
}
const changingToSame = computed(() => currentSlot(slot.value))
if (props.guest) {
  watch([doctorId, day, slot], () => {
    saveGuestSlot(
      hasSlot.value ? { doctorId: doctorId.value, day: day.value, slot: slot.value } : undefined,
      'picker',
    )
  })
}
const loadingError = ref('')
const timeGroups = computed(() => {
  const slots =
    selected.value?.slots.filter((s) => s.code !== 'WALK_IN' && (!s.elapsed || currentSlot(s.code))) || []
  return ['上午', '下午'].flatMap((name, i) => {
    const all = slots.filter((s) => (i === 0 ? s.code < '12:00' : s.code >= '12:00'))
    if (!all.length) return []
    return [{ name, list: all.filter((s) => s.offered !== false || currentSlot(s.code)) }]
  })
})
const immediate = computed(() => selected.value?.slots.find((s) => s.code === 'WALK_IN'))
const aliases: Record<string, string> = {
  心内: '心血管内科',
  心内科: '心血管内科',
  呼吸科: '呼吸内科',
  消化科: '消化内科',
}
const tokens = computed(() =>
  search.value
    .trim()
    .split(/[\s，,、]+/)
    .filter(Boolean),
)
function matches(d: Availability) {
  if (dept.value && dept.value !== d.department) return false
  const fields = [d.name, d.department, d.title, d.room].join(' ')
  return tokens.value.every((token) =>
    fields.includes(Object.hasOwn(aliases, token) ? aliases[token]! : token),
  )
}
// Only compare the active card. A cashier's worklist contains other patients.
const myAppointments = computed(() =>
  !patient || props.guest || !profile
    ? []
    : h.visits.filter(
        (v) =>
          v.patientId === profile.id &&
          v.id !== previous?.id &&
          ['BOOKED', 'WAITING', 'CALLED', 'IN_VISIT'].includes(v.visitState),
      ),
)
function hasVisit(id: number, date: string) {
  return myAppointments.value.find((v) => v.doctorId === id && v.visitDay === date)
}
function overlap(date: string, code: string) {
  if (!code || code === 'WALK_IN') return
  return myAppointments.value.find((v) => v.visitDay === date && v.slotCode === code)
}
const booked = computed(() => patient && !!selected.value && hasVisit(doctorId.value, day.value))
const conflict = computed(() => !booked.value && hasSlot.value && overlap(day.value, slot.value))
const freeInstead = computed(() => {
  if (!conflict.value) return
  const free = selected.value?.slots.filter(
    (s) =>
      !s.elapsed &&
      s.remaining > 0 &&
      s.code !== 'WALK_IN' &&
      !currentSlot(s.code) &&
      !overlap(day.value, s.code),
  )
  return free?.find((s) => s.code > slot.value)?.code || free?.[0]?.code
})
const shown = computed(() =>
  doctors.value
    .filter((d) => matches(d) && (!onlyFree.value || (d.remaining > 0 && !hasVisit(d.id, day.value))))
    .sort((a, b) => Number(!a.remaining) - Number(!b.remaining)),
)
function freeOn(p: ScheduleDay) {
  return p.doctors.some(
    (d) =>
      (doctorId.value ? d.id === doctorId.value : matches(d)) &&
      !hasVisit(d.id, p.day) &&
      d.slots.some(
        (s) =>
          s.remaining > 0 && !s.elapsed && !(previous?.doctorId === d.id && previous.visitDay === p.day && previous.slotCode === s.code),
      ),
  )
}
const canChoose = computed(() => {
  const plan = week.value.find((p) => p.day === day.value)
  return !!plan && freeOn(plan)
})
const alternative = computed(() => {
  const options = week.value.filter(
    (p) =>
      p.day !== day.value &&
      p.doctors.some(
        (d) =>
          (doctorId.value ? d.id === doctorId.value : matches(d)) &&
          !hasVisit(d.id, p.day) &&
          d.slots.some(
            (s) =>
              s.code !== 'WALK_IN' &&
              !s.elapsed &&
              s.remaining > 0 &&
              !overlap(p.day, s.code) &&
              !(previous?.doctorId === d.id && previous.visitDay === p.day && previous.slotCode === s.code),
          ),
      ),
  )
  return (options.find((d) => d.day > day.value) || options.at(-1))?.day
})
// For a full clinic, show the next opening for this doctor and another option
// in the same department. A paid visit changes only after explicit confirmation.
const colleague = computed(() => {
  const doc = selected.value
  if (!doc || doc.remaining) return
  const choices = doctors.value.filter(
    (d) =>
      d.id !== doc.id &&
      d.department === doc.department &&
      d.remaining > 0 &&
      (!patient || !hasVisit(d.id, day.value)),
  )
  const first = choices
    .map((d) => ({
      doctor: d,
      slot: d.slots.find((s) => !s.elapsed && s.remaining > 0 && !overlap(day.value, s.code))?.code,
    }))
    .filter((c) => c.slot)
  const sortKey = (s?: string) => (s === 'WALK_IN' ? '' : s || '99:99')
  return first.sort(
    (a, b) => sortKey(a.slot).localeCompare(sortKey(b.slot)) || a.doctor.fee - b.doctor.fee,
  )[0]
})
function seeColleague() {
  const candidate = colleague.value
  if (!candidate?.slot) return
  chooseDoctor(candidate.doctor.id)
  selectTime(candidate.slot)
}
// Keep suggestions in the selected department. Walk-in tickets require an
// arrival today, so they are never silently substituted for a timed visit.
const firstTimed = computed(() => {
  if (!patient || doctorId.value || previous || (!dept.value && !search.value.trim())) return
  const matched = doctors.value.filter(matches)
  if (new Set(matched.map((d) => d.department)).size !== 1) return
  for (const plan of week.value) {
    if (plan.day < day.value) continue
    const candidates = plan.doctors
      .filter((d) => matches(d) && d.remaining > 0 && !hasVisit(d.id, plan.day))
      .flatMap((doctor) => {
        const found = doctor.slots.find(
          (s) => s.code !== 'WALK_IN' && s.remaining > 0 && !s.elapsed && !overlap(plan.day, s.code),
        )
        return found ? [{ doctor, day: plan.day, slot: found.code }] : []
      })
    if (candidates.length)
      return candidates.sort(
        (a, b) => a.slot.localeCompare(b.slot) || a.doctor.fee - b.doctor.fee || a.doctor.id - b.doctor.id,
      )[0]
  }
})
function chooseFirst() {
  const candidate = firstTimed.value
  if (!candidate || loading.value) return
  chooseDay(candidate.day)
  chooseDoctor(candidate.doctor.id)
  slot.value = candidate.slot
}
function top() {
  nextTick(() => scroll.value?.scrollTo({ top: 0 }))
}
let sequence = 0
async function refresh() {
  const id = ++sequence
  loading.value = true
  loadingError.value = ''
  try {
    const result = await api<ScheduleDay[]>('/appointments/week' + (previous ? '?move=' + previous.id : ''))
    if (id !== sequence) return
    week.value = result
    if (!week.value.some((d) => d.day === day.value)) {
      day.value = result[0]!.day
      slot.value = ''
    }
    if (!selected.value && !previous) doctorId.value = 0
    if (slot.value && !hasSlot.value) {
      slot.value = ''
      warning.value = '刚才选择的时段已不可用，请重新选择。'
    }
  } catch (e) {
    if (id === sequence) loadingError.value = (e as Error).message
  } finally {
    if (id === sequence) loading.value = false
  }
}
onMounted(() => {
  void refresh()
  if (patient && !props.guest && !previous) {
    api<{ cards: { id: number; name: string }[] }>('/account/family')
      .then((res) => {
        cards.value = res.cards
      })
      .catch(problem)
  }
})
async function switchPatient() {
  const target = activeCard.value
  if (!target || target === profile?.id) return
  submitting.value = true
  try {
    await h.switchCard(target)
    if (h.data?.profile?.id === target) h.openRegistration(doctorId.value, day.value, slot.value)
  } catch (e) {
    activeCard.value = profile?.id
    problem(e)
  } finally {
    submitting.value = false
  }
}
function clearSearch() {
  search.value = ''
  dept.value = ''
  onlyFree.value = false
}
function existing() {
  const id = booked.value && booked.value.id
  close()
  if (id) h.view(id)
}
function selectTime(code: string) {
  slot.value = code
  warning.value = ''
}
function chooseDay(date: string) {
  if (date === day.value) return
  day.value = date
  slot.value = warning.value = ''
  top()
}
// Keep the search focused through the tap. Blurring on mousedown would
// reinsert the date picker between pointer-down and click in a short viewport.
function keepResultsStill(event: MouseEvent) {
  if (document.documentElement.classList.contains('keyboard-open') &&
    document.activeElement?.matches('.book-search input')) event.preventDefault()
}
function chooseDoctor(id: number) {
  doctorId.value = id
  slot.value = warning.value = ''
  top()
}
function close() {
  if (submitting.value) return
  if (props.guest) {
    emit('close')
    return
  }
  h.show = ''
  h.focusDay = h.focusSlot = ''
  h.focusDoctor = 0
  h.rescheduleVisit = undefined
}
async function submit() {
  const d = selected.value
  if (
    !d ||
    !hasSlot.value ||
    changingToSame.value ||
    loading.value ||
    submitting.value ||
    loadingError.value ||
    booked.value
  )
    return
  const choice = { doctorId: d.id, day: day.value, slot: slot.value }
  if (props.guest) {
    emit('login', { ...choice, doctorName: d.name, department: d.department })
    return
  }
  if (previous) {
    if (
      !(await confirm(
        previous.realName +
          ' · ' +
          d.department +
          '\n原预约 ' + h.doctor(previous.doctorId).name + ' ' +
          previous.visitDay +
          ' ' +
          slotText(previous.slotCode) +
          '\n改为 ' + d.name + ' ' +
          day.value +
          ' ' +
          slotText(slot.value) +
          '\n' + priceNote.value + '，确认成功后才释放原号。',
        '确认改约',
        '确认改约',
      ))
    )
      return
    const exchange = { ...choice, revision: previous.bookingRevision, expectedFee: d.fee }
    if (difference.value > 0) {
      h.checkout = {label: '改约补差 · ' + d.department + ' · ' + d.name, amount:difference.value, registerId: previous.id, exchange}
      return
    }
    submitting.value = true
    try {
      const result = await api<{ queueNo: number }>(
        '/appointments/' + previous.id + '/reschedule',
        exchange,
        'PUT',
      )
      submitting.value = false
      close()
      success('已改约至 ' + choice.day + '，新凭证 ' + ticket(result.queueNo))
      await h.refresh(patient ? h.today : choice.day, true)
    } catch (e) {
      warning.value = (e as Error).message
      submitting.value = false
      await refresh()
    }
    return
  }
  if (
    !patient &&
    (!realName.value.trim() || (repeat.value && !card.value))
  ) {
    warning.value = '请补全就诊人信息。'
    return
  }
  const identity = !patient && !repeat.value ? readIdentity(idNumber.value, h.today) : null
  if (identity && 'error' in identity) {
    warning.value = identity.error
    return
  }
  h.checkout = {
    label: '挂号费 · ' + d.department + ' · ' + d.name,
    amount: d.fee,
    registration: {
      ...choice,
      realName: realName.value,
      ...(identity || { age: profile?.age ?? 0, gender: profile?.gender || '' }),
      cardId: repeat.value ? Number(card.value) : profile?.id,
      expectedFee: d.fee,
      expectedDoctor: d.name,
      expectedDepartment: d.department,
    },
  }
}
usePatientBack(20, () => {
  if (submitting.value) return
  if(finding.value) showFinder(false)
  else if (!previous && doctorId.value) chooseDoctor(0)
  else close()
}, () => !previous && (doctorId.value || finding.value) ? 2 : 1)
</script>
<template>
  <ElDialog
    v-if="!h.checkout"
    :model-value="true"
    append-to-body
    :title="flowTitle"
    class="booking-dialog"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    :width="680"
    @close="close"
  >
    <template #header="{ titleId }">
      <div class="book-title">
        <button v-if="finding" type="button" @click="showFinder(false)" aria-label="返回挂号列表"><I name="ChevronLeft" :size="22" /></button>
        <button v-else-if="doctorId && !previous" type="button" @click="chooseDoctor(0)" aria-label="返回医生列表">
          <I name="ChevronLeft" :size="22" />
        </button>
        <h2 :id="titleId">{{ finding?'智能导诊':flowTitle }}</h2>
        <span v-if="!previous && !finding" class="book-step"
          >{{ doctorId ? '2/2' : '1/2' }} <span>{{ doctorId ? '选择时段' : '选择医生' }}</span></span
        >
        <PatientTextSize v-if="patient" />
      </div>
    </template>
    <div class="book-scroll" ref="scroll">
      <SmartTriage v-if="finding" :departments="departments" @select="chooseDepartment" @close="showFinder(false)" />
      <form v-else @submit.prevent="submit" id="visit-booking" class="form book-form">
        <section v-if="previous" class="book-who">
          <span class="book-family" v-if="patient && h.board.actor.ownerId !== h.board.actor.patientId"
            >家人代办</span
          >
          <strong>{{ previous.realName }} · 原预约 {{ h.doctor(previous.doctorId).name }} {{ money(previous.registrationFee) }}</strong>
          <span class="old-book-time">{{ previous.visitDay }}　{{ slotText(previous.slotCode) }}</span>
        </section>
        <section v-else-if="patient && !guest" class="book-who">
          <I name="CreditCard" :size="18" />
          <span class="book-family" v-if="h.board.actor.ownerId !== h.board.actor.patientId">家人代办</span>
          <span v-else>就诊人</span>
          <select
            aria-label="切换就诊人"
            v-if="cards.length > 1"
            v-model.number="activeCard"
            @change="switchPatient"
            :disabled="submitting"
          >
            <option v-for="person in cards" :key="person.id" :value="person.id">
              {{ person.name }} · {{ person.id }}
            </option>
          </select>
          <strong v-else>{{ realName }} · {{ profile?.age }} 岁</strong>
          <small class="last" v-if="cards.length <= 1">卡号 {{ profile?.id }}</small>
        </section>
        <RegistrationIdentity
          v-else-if="!patient"
          v-model:name="realName"
          v-model:id-number="idNumber"
          @update:id-number="warning = ''"
          v-model:repeat="repeat"
          v-model:card="card"
        />
        <div v-if="loadingError" class="book-empty" role="alert">
          {{ loadingError }}<button type="button" class="secondary" @click="refresh">重新加载</button>
        </div>
        <p v-else-if="!week.length && loading" class="book-empty" role="status">正在查询七天号源…</p>
        <template v-else>
          <section v-if="!doctorId">
            <button v-if="patient" class="find-dept" type="button" @click="showFinder(true)">
              <I name="Sparkles" :size="18" /><span>不知道挂哪科？</span><strong>智能导诊</strong><I name="ChevronRight" :size="16" />
            </button>
            <label class="book-search">
              <I name="Search" :size="18" /><input
                v-model.trim="search"
                type="search"
                autocomplete="off"
                aria-label="搜索科室或医生"
                placeholder="搜索科室、医生姓名或职称"
                @keydown.enter.prevent
              />
            </label>
            <div class="book-depts" role="group" aria-label="选择科室">
              <button
                type="button"
                v-for="dep in ['', ...departments]"
                :key="dep"
                :aria-pressed="dep === dept"
                @click="dept = dep"
              >
                {{ dep || '全部科室' }}
              </button>
            </div>
          </section>
          <div v-if="previous && doctors.length > 1" class="exchange-clinic" role="group" aria-label="改约同科医生">
            <b>同科改约</b>
            <button v-for="d in doctors" type="button" :key="d.id" :aria-pressed="doctorId===d.id"
              @click="chooseDoctor(d.id)">
              <strong>{{ d.name }} <span>{{ d.id===previous.doctorId ? '原医生' : d.id===previous.substituteId ? '建议替诊' : '同科' }}</span></strong>
              <small>{{ money(d.fee) }} · {{ d.suspended ? '停诊' : d.remaining ? '有号' : '已满' }}</small>
            </button>
          </div>
          <section v-if="selected" class="book-selected">
            <div class="book-doc-symbol"><I name="Stethoscope" :size="23" /></div>
            <div>
              <h3>
                {{ selected.name }} <small>{{ selected.title }}</small>
              </h3>
              <span>{{ selected.department }} · {{ selected.room }}</span>
            </div>
            <strong class="last">{{ money(selected.fee) }}</strong>
          </section>
          <DoctorPreference v-if="patient && !props.guest && selected && profile && profile.id===h.data?.actor.patientId"
            :key="profile.id+'-'+selected.id" :id="selected.id" :name="selected.name" />
          <section>
            <div class="book-line">
              <h3>就诊日期</h3>
              <button type="button" class="link last" :disabled="loading" @click="refresh">
                <I name="RefreshCw" :size="14" />{{ loading ? '更新中' : '刷新号源' }}
              </button>
            </div>
            <div class="book-week" role="group" aria-label="选择就诊日期">
              <button
                v-for="(plan, i) in week"
                :key="plan.day"
                type="button"
                :aria-pressed="day === plan.day"
                :aria-label="
                  dayLabel(plan.day, i) + ' ' + dateText(plan.day) + (freeOn(plan) ? ' 有号' : ' 无号')
                "
                @click="chooseDay(plan.day)"
              >
                <span>{{ dayLabel(plan.day, i) }}</span>
                <b>{{ Number(plan.day.slice(5, 7)) }}/{{ Number(plan.day.slice(-2)) }}</b>
                <small :class="{ none: !freeOn(plan) }">{{ freeOn(plan) ? '有号' : '无号' }}</small>
              </button>
            </div>
          </section>
          <section v-if="!doctorId">
            <div class="book-line">
              <h3>
                {{ dept || '出诊医生' }} <small>{{ shown.length }} 位</small>
              </h3>
              <label class="only-free last"><input type="checkbox" v-model="onlyFree" />只看有号</label>
            </div>
            <button
              v-if="firstTimed"
              type="button"
              class="first-slot"
              @click="chooseFirst"
              :disabled="loading"
            >
              <I name="Clock3" :size="20" />
              <span>
                <small>从所选日期起{{ myAppointments.length ? '，避开已有预约' : '' }}</small>
                <b class="line-pairs"><span>最早分时号</span><span>{{ dateText(firstTimed.day) }}</span></b>
                <span class="line-pairs"><span>{{ slotText(firstTimed.slot) }}</span>
                <span>{{ firstTimed.doctor.name }} · {{ money(firstTimed.doctor.fee) }}</span></span>
              </span>
              <I name="ChevronRight" :size="17" class="last" />
            </button>
            <div class="book-results" @mousedown="keepResultsStill">
              <button
                v-for="d in shown"
                :key="d.id"
                type="button"
                class="book-doctor"
                @click="chooseDoctor(d.id)"
              >
                <span>
                  <span class="book-department">{{ d.department }}</span
                  ><b>{{ d.name }}</b>
                  <small>{{ d.title }} · {{ d.room }}</small>
                </span>
                <span class="last">
                  <b>{{ money(d.fee) }}</b
                  ><small v-if="hasVisit(d.id, day)" class="booked-here">已挂号 · 查看</small
                  ><small v-else :class="{ none: !d.remaining }">{{
                    d.remaining ? '余 ' + d.remaining + ' 号' : d.suspended ? '停诊 · 换日' : '已满 · 换日'
                  }}</small>
                </span>
                <I name="ChevronRight" :size="17" />
              </button>
              <div v-if="!shown.length" class="book-empty">
                <span>{{
                  onlyFree && doctors.some(matches) ? '这一天暂无可约号源' : '没有符合条件的医生'
                }}</span>
                <button
                  v-if="onlyFree && alternative"
                  type="button"
                  class="secondary"
                  @click="chooseDay(alternative)"
                >
                  查看 {{ dateText(alternative) }} 的号源
                </button>
                <button class="link" type="button" @click="clearSearch">清除筛选</button>
              </div>
            </div>
            <div class="book-foot list-tip">
              <I name="Clock3" :size="15" />可约今天起七天内的号源，费用以确认页为准
            </div>
          </section>
          <div v-else-if="booked" class="book-empty">
            <strong>这一天已经挂过这位医生的号</strong>
            <span>请查看已有就诊记录，或选择其他日期。</span>
            <button class="secondary" type="button" @click="existing">查看已有预约</button>
          </div>
          <div v-else-if="!canChoose" class="book-empty">
            <strong>{{
              selected?.suspended
                ? '医生当天停诊'
                : previous && previous.visitDay === day
                  ? '当天没有其他可改约时段'
                  : '当天暂无可约号源'
            }}</strong>
            <button type="button" class="secondary colleague-slot" v-if="colleague" @click="seeColleague">
              <b>同科室当天有号 · {{ colleague.doctor.name }}</b>
              <span
                >{{ slotText(colleague.slot) }} · 挂号费 {{ money(colleague.doctor.fee) }}
                <I name="ChevronRight" :size="14"
              /></span>
            </button>
            <button type="button" class="secondary" v-if="alternative" @click="chooseDay(alternative)">
              查看 {{ selected?.name }} {{ dateText(alternative) }} 的号源
            </button>
            <button v-else-if="!previous" type="button" class="link" @click="chooseDoctor(0)">
              查看其他医生
            </button>
            <span v-else>请保留原预约或联系挂号窗口。</span>
          </div>
          <section v-if="selected && !booked && (canChoose || selected.slots.some(canWait))" class="book-times">
            <p v-if="waitHere" class="move-note">当天已候补 {{ slotText(waitHere.slot) }}，可前往首页查看进度或取消。</p>
            <h3>选择到院时段</h3>
            <p v-if="previous && previous.visitDay === day && previous.doctorId===doctorId" class="move-note" role="status">
              原时段已保留，请选其他时段或日期。
            </p>
            <button
              v-if="immediate"
              type="button"
              class="book-now"
              :disabled="!immediate.remaining || currentSlot('WALK_IN')"
              :class="{ 'current-slot': currentSlot('WALK_IN') }"
              :aria-pressed="slot === 'WALK_IN'"
              @click="selectTime('WALK_IN')"
            >
              <I name="TicketCheck" /><span
                ><b>{{ currentSlot('WALK_IN') ? '原预约 · 当日现场号' : '今天就诊 · 现场号' }}</b
                ><small>{{
                  patient || previous ? '挂号后到院报到，再按顺序候诊' : '已到院，付款后直接排队候诊'
                }}</small></span
              >
              <I v-if="slot === 'WALK_IN'" name="CheckCircle2" class="last" />
            </button>
            <template v-for="group in timeGroups" :key="group.name">
              <h4>{{ group.name }}</h4>
              <p v-if="!group.list.length" class="no-offer">该时段未安排分时号</p>
              <div v-else class="book-slots">
                <button
                  v-for="s in group.list"
                  :key="s.code"
                  type="button"
                  :disabled="(!s.remaining && !canWait(s)) || currentSlot(s.code) || submitting"
                  :class="{ 'current-slot': currentSlot(s.code), 'wait-slot': canWait(s) }"
                  :aria-current="currentSlot(s.code) ? 'time' : undefined"
                  :aria-pressed="slot === s.code"
                  @click="canWait(s) ? requestWait(s.code) : selectTime(s.code)"
                >
                  <b>{{ slotText(s.code) }}</b
                  ><small v-if="currentSlot(s.code)">原预约</small
                  ><small v-else-if="canWait(s)">已满 · 候补</small><small v-else-if="s.remaining && overlap(day, s.code)" class="slot-busy">有其他预约</small
                  ><small v-else>{{ s.remaining ? '余 ' + s.remaining + ' 号' : '已满' }}</small>
                </button>
              </div>
            </template>
            <p v-if="previous" class="book-tip">改约成功后释放原时段。{{ priceNote }}。</p>
            <p v-else class="book-tip">时段为到院建议时间。挂号费模拟支付成功才占号，接诊前可退号退款。</p>
          </section>
        </template>
      </form>
    </div>
    <template #footer>
      <p v-if="warning" class="booking-warning" role="alert">{{ warning }}</p>
      <div v-if="conflict && !loadingError" class="book-conflict" role="status">
        <span>这个时段已有{{ h.doctor(conflict.doctorId).department }}预约，建议错开。</span>
        <button
          v-if="freeInstead"
          type="button"
          :disabled="loading || submitting"
          @click="selectTime(freeInstead)"
        >
          改选 {{ freeInstead }}
        </button>
      </div>
      <section class="book-confirm" v-if="selected && canChoose && !booked">
        <div>
          <small v-if="previous && hasSlot" class="exchange-price">{{ priceNote }}</small>
          <b>{{ hasSlot ? slotText(slot) : previous ? '请选择新时段' : '请选择时段' }}</b
          ><small
            ><span class="book-footer-day">{{ dateText(day) }}</span
            ><span class="book-short-date">{{ day.slice(5).replace('-', '/') }}</span> ·
            <span class="book-name">{{ selected.name }}</span></small
          >
        </div>
        <button
          type="submit"
          form="visit-booking"
          class="primary last"
          :disabled="!hasSlot || changingToSame || submitting || loading || !!loadingError"
        >
          {{
            submitting
              ? '处理中…'
              : guest
                ? '登录后预约'
                : previous
                  ? difference > 0 && hasSlot ? '去补差' : '确认改约'
                  : '去缴费 ' + money(selected.fee)
          }}<I name="ArrowRight" :size="16" />
        </button>
      </section>
      <div class="book-foot" v-else-if="doctorId || warning">
        <I name="Clock3" :size="15" />
        {{ previous ? '未确认前原预约保持有效' : '可约今天起七天内的号源，费用以确认页为准' }}
      </div>
    </template>
  </ElDialog>
</template>
<style>
.exchange-clinic { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.exchange-clinic > b {font-size:0.95em; margin-right:6px}
.exchange-clinic button {display:grid;gap:5px;flex:1 1 110px;border:1px solid var(--edge);border-radius:12px;padding:10px 8px;text-align:left;color:var(--night-copy, #204c48);background:var(--night-surface, white)}
.exchange-clinic [aria-pressed=true] {border-color:var(--accent); box-shadow:inset 0 0 0 1px var(--accent);background:var(--faint)}
.exchange-clinic span,.exchange-clinic small {font-size:0.85em;color:var(--night-copy, #486865);font-weight:500}
.booking-dialog .book-slots .wait-slot {border:1px dashed var(--night-edge, #b18c5d);background:var(--night-well, #fffaf1);color:var(--night-copy-amber, #73430b)}
.booking-dialog .wait-slot small,.booking-dialog .exchange-price {color:var(--night-copy-amber, #854310);font-weight:650}
@media(max-width:540px) { .exchange-clinic > b{width:100%} .exchange-clinic button{flex-basis:42%} }
.booking-dialog.el-dialog {
  --el-dialog-padding-primary: 0;
  --el-dialog-margin-top: min(4vh, 32px);
  --accent: #007666;
  --faint: var(--night-well, #edfaf6);
  --edge: var(--night-edge, #dbe8e6);
  --book-pad: 24px;
  display: flex;
  flex-direction: column;
  max-width: calc(100vw - 28px);
  max-height: min(92dvh, 940px);
  overflow: hidden;
  margin-bottom: var(--el-dialog-margin-top);
  padding: 0;
  color: var(--night-title, #183b3a);
  background: var(--night-surface, #fff);
  box-shadow: 0 20px 84px #0c363a26;
}
.booking-dialog .el-dialog__header {
  padding: 0 var(--book-pad);
  border-bottom: 1px solid var(--edge);
  flex: none;
  margin: 0;
}
.booking-dialog .book-title {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 61px;
  padding-right: 30px;
}
.book-title h2 {
  font-size: 20px;
  color: var(--night-title, #133834);
  letter-spacing: 0.2px;
}
.book-title span {
  font-size: 13px;
  color: var(--mid);
}
.book-title button:not(.large-type) {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  margin: 0 -7px 0 -11px;
  color: var(--accent);
}
.booking-dialog .book-title .large-type {
  margin-left: auto;
  font-size: 15px;
}
.book-title h2,
.book-step {
  white-space: nowrap;
}
.booking-dialog .book-family {
  background: var(--night-tint-amber, #ffe9b5);
  color: var(--night-copy-amber, #673806);
  font-weight: 650;
  padding: 3px 7px;
  border-radius: 5px;
}
.booking-dialog .el-dialog__headerbtn {
  top: 8px;
  right: 9px;
  width: 44px;
  height: 44px;
  font-size: 20px;
}
.booking-dialog .el-dialog__body {
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  padding: 0;
}
.booking-dialog .book-scroll {
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  padding: 18px var(--book-pad) 22px;
  scroll-padding-top: 14px;
}
.booking-dialog .book-form {
  display: flex;
  flex-direction: column;
  gap: 18px;
  margin: 0;
}
.booking-dialog h3 {
  font-size: 16px;
  color: var(--night-title, #163b38);
  margin: 0;
  line-height: 1.5;
}
.booking-dialog small {
  font-size: 13px;
  font-weight: 450;
  color: var(--night-subtle, #607776);
  line-height: 1.55;
}
.booking-dialog .book-who {
  display: flex;
  gap: 9px;
  align-items: center;
  background: var(--faint);
  border-radius: 12px;
  color: var(--night-copy-mint, #185348);
  padding: 11px 14px;
  font-size: 15px;
  min-height: 46px;
  flex-wrap: wrap;
}
.booking-dialog .old-book-time {
  white-space: nowrap;
}
.booking-dialog .book-who select {
  max-width: 70%;
  width: auto;
  flex: 1;
  background: var(--night-surface, #fff);
  color: var(--night-copy-mint, #07594c);
  min-width: 0;
  height: 44px;
}
.find-dept {
  display:flex;align-items:center;gap:7px;min-height:44px;padding:8px 12px;border-radius:12px;
  margin:0 0 10px;width:100%;background:var(--mint);color:var(--teal-dark);font-size:15px;
}
.find-dept strong{margin-left:auto}
.care-large .find-dept{font-size:17px}
.keyboard-open .booking-dialog .find-dept{display:none}
.booking-dialog label.book-search {
  display: flex;
  flex-direction: row;
  align-items: center;
  background: var(--night-well, #f4f7f8);
  border-radius: 11px;
  padding: 0 14px;
  color: var(--night-subtle, #617879);
  gap: 8px;
  border: 1px solid transparent;
}
.booking-dialog .book-search:focus-within {
  border-color: var(--accent);
}
.booking-dialog .book-search input {
  background: none;
  padding: 0;
  border: 0;
  min-width: 0;
  width: 100%;
  height: 45px;
  color: var(--night-title, #193c39);
  box-shadow: none;
  font-size: 16px;
  outline: 0;
}
.book-depts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}
.book-depts button {
  min-height: 38px;
  padding: 5px 13px;
  border-radius: 9px;
  color: var(--night-copy, #355856);
  font-size: 14px;
  background: var(--night-well, #f1f6f5);
  font-weight: 500;
}
.book-depts [aria-pressed='true'] {
  color: white;
  background: var(--night-solid-brand, var(--accent));
  font-weight: 610;
}
.first-slot {
  display: flex;
  align-items: center;
  text-align: left;
  gap: 10px;
  padding: 12px 14px;
  width: 100%;
  color: var(--night-copy-mint, #084e49);
  border-radius: 14px;
  border: 1px solid var(--night-edge, #b4ddd4);
  background: var(--faint);
  font-size: 15px;
  line-height: 1.6;
  margin: 4px 0 12px;
  font-variant-numeric: tabular-nums;
}
.line-pairs{display:flex;flex-wrap:wrap;column-gap:8px}
.line-pairs > span{white-space:nowrap;max-width:100%;overflow:hidden;text-overflow:ellipsis}
.first-slot > span {
  display: grid;
  min-width: 0;
  overflow-wrap: anywhere;
}
.first-slot > svg {
  flex-shrink: 0;
  color: var(--accent);
}
.first-slot:hover {
  border-color: var(--accent);
}
.book-line {
  display: flex;
  align-items: center;
  margin: 0 0 6px;
}
.book-line .link {
  min-height: 34px;
}
.booking-dialog .book-line label.only-free {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 5px;
  font-weight: 460;
  min-height: 34px;
  font-size: 14px;
  cursor: pointer;
}
.booking-dialog .only-free input[type='checkbox'] {
  width: 17px;
  height: 17px;
  margin: 0;
  padding: 0;
  accent-color: var(--accent);
}
.book-week {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}
.book-week button {
  display: grid;
  align-content: center;
  text-align: center;
  justify-items: center;
  gap: 1px;
  min-height: 81px;
  line-height: 1.45;
  background: var(--night-well, #f5f8f8);
  color: var(--night-copy, #4c6264);
  font-size: 14px;
  padding: 7px 0;
  border-radius: 11px;
}
.book-week b {
  font-size: 16px;
  letter-spacing: -0.4px;
  font-weight: 630;
  color: var(--night-title, #1d3d40);
  font-variant-numeric: tabular-nums;
}
.book-week small,
.book-doctor .last small,
.book-slots small {
  color: var(--night-copy-mint, #00745f);
}
.book-week .none,
.book-doctor .last .none {
  color: var(--night-subtle, #777f85);
}
.book-week button[aria-pressed='true'] {
  background: var(--night-solid-brand, var(--accent));
  box-shadow: 0 3px 9px #0077651c;
}
.book-week button[aria-pressed='true'],
.book-week button[aria-pressed='true'] * {
  color: white;
}
.book-results {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.book-doctor,
.book-selected {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 15px 12px;
  border-radius: 13px;
  border: 1px solid var(--edge);
  background: var(--night-surface, #fff);
  text-align: left;
  min-width: 0;
  color: var(--night-title, #173f3b);
  font-size: 16px;
}
.book-doctor b {
  font-weight: 650;
}
.book-doctor .book-department {
  font-size: 14px;
  color: var(--night-copy-mint, #086a5e);
  margin-right: 10px;
  font-weight: 580;
}
.book-doctor small {
  display: block;
  margin-top: 4px;
}
.book-doctor .last {
  text-align: right;
  white-space: nowrap;
  font-size: 15px;
  color: var(--night-title, #173f3b);
}
.book-doctor > svg {
  color: var(--night-subtle, #7c9494);
  flex-shrink: 0;
}
.book-selected {
  background: var(--night-well, #f5f9f9);
  padding: 14px 16px;
  gap: 12px;
}
.book-selected h3 {
  font-size: 18px;
}
.book-selected span {
  font-size: 14px;
  color: var(--night-copy, #4e6666);
}
.book-selected strong {
  font-size: 19px;
  color: var(--night-copy-mint, #006b5e);
}
.book-doc-symbol {
  display: grid;
  place-items: center;
  background: var(--night-tint-mint, #ddf2ed);
  border-radius: 12px;
  color: var(--night-copy-mint, #027768);
  flex: 0 0 45px;
  height: 45px;
}
.book-times h4 {
  font-size: 14px;
  font-weight: 520;
  margin: 14px 0 7px;
  color: var(--night-copy, #516967);
}
.book-now {
  width: 100%;
  display: flex;
  gap: 13px;
  align-items: center;
  line-height: 1.5em;
  border: 1px solid var(--edge);
  padding: 13px 15px;
  margin-top: 10px;
  border-radius: 11px;
  text-align: left;
  color: var(--accent);
  font-size: 16px;
}
.book-now small {
  display: block;
}
.book-slots {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 9px;
}
.book-slots button {
  display: grid;
  gap: 3px;
  min-height: 58px;
  align-content: center;
  justify-content: center;
  padding: 8px 1px;
  font-size: 15px;
  border: 1px solid var(--edge);
  border-radius: 10px;
  line-height: 1.4;
}
.book-slots b {
  font-weight: 560;
  letter-spacing: -0.2px;
}
.book-slots button[aria-pressed='true'],
.book-now[aria-pressed='true'] {
  box-shadow: inset 0 0 0 0.5px var(--accent);
  border-color: var(--accent);
  background: var(--faint);
  color: var(--accent);
}
.book-slots button:disabled {
  background: var(--night-well, #f5f6f7);
  color: var(--night-subtle, #79848b);
  opacity: 1;
}
.book-slots button:disabled small {
  color: var(--night-subtle, #777);
}
.booking-dialog button.current-slot:disabled,
.booking-dialog button.current-slot:disabled small {
  color: var(--night-copy-blue, #245293);
  border-color: var(--night-edge-blue, #95b5de);
  background: var(--night-tint-blue, #edf5ff);
  opacity: 1;
}
.move-note,
.no-offer {
  font-size: 15px;
  line-height: 1.5;
  margin: 7px 0;
}
.move-note {
  color: var(--night-copy-blue, #245293);
}
.no-offer {
  color: var(--night-subtle, #607776);
}
.book-tip {
  margin: 13px 0 0;
  font-size: 14px;
  color: var(--night-copy, #5f707c);
}
.book-empty {
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 12px;
  padding: 30px 8px;
  grid-column: 1/-1;
  color: var(--mid);
  font-size: 15px;
}
.book-empty .secondary.colleague-slot {
  display: grid;
  justify-items: start;
  background: var(--faint);
  border-color: var(--edge);
  gap: 4px;
  padding: 13px 18px;
  height: auto;
  white-space: normal;
  text-align: left;
}
.colleague-slot span {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
}
.book-empty .link,
.book-empty .secondary {
  min-height: 44px;
}
.booking-dialog .el-dialog__footer {
  display: block;
  flex: none;
  box-shadow: 0 -5px 14px #13433b06;
  background: var(--night-surface, #fff);
  border-top: 1px solid var(--night-edge, #e5edeb);
  padding: 12px var(--book-pad);
  margin: 0;
}
.book-doctor .booked-here {
  color: var(--night-copy-blue, #275b92);
}
.booking-dialog .slot-busy {
  color: var(--night-copy-amber, #925114);
}
.book-conflict {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  padding: 6px 10px;
  background: var(--night-well, #fff6e5);
  color: var(--night-copy-amber, #744309);
  border-radius: 10px;
  font-size: 15px;
  text-align: left;
  line-height: 1.45;
}
.book-conflict span {
  min-width: 0;
  overflow-wrap: anywhere;
}
.book-conflict button {
  flex-shrink: 0;
  min-height: 44px;
  margin-left: auto;
  padding: 0 8px;
  border: 1px solid var(--night-edge-amber, #d6b27c);
  border-radius: 8px;
  font-weight: 600;
  color: inherit;
  background: var(--night-surface, #fff);
}
.care-large .book-conflict {
  font-size: 17px;
}
.booking-dialog .book-confirm {
  display: flex;
  align-items: center;
  gap: 8px;
  text-align: left;
}
.book-confirm b {
  font-size: 16px;
}
.book-confirm small {
  display: block;
}
.book-confirm .book-short-date {
  display: none;
}
.book-confirm .book-name {
  display: inline-block;
  max-width: 100%;
  overflow-wrap: anywhere;
}
.book-confirm .primary {
  min-height: 48px;
  font-size: 16px;
  white-space: nowrap;
  padding: 0 18px;
}
.booking-dialog .el-dialog__footer:empty {
  display: none;
}
.booking-dialog .book-foot.list-tip {
  margin-top: 16px;
  padding-bottom: env(safe-area-inset-bottom);
}
.book-foot {
  color: var(--night-subtle, #5e7677);
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: center;
  min-height: 24px;
}
.booking-warning {
  margin-bottom: 8px;
  color: var(--red);
  text-align: left;
}
@media (hover: hover) {
  .book-doctor:hover,
  .book-now:hover,
  .book-slots button:not(:disabled):hover,
  .book-week button[aria-pressed='false']:hover,
  .book-depts button[aria-pressed='false']:hover {
    color: var(--accent);
    background: var(--faint);
    box-shadow: inset 0 0 0 1px #9fd2c6;
  }
}
@media (max-width: 680px) {
  .booking-dialog.el-dialog {
    --book-pad: 16px;
    --el-dialog-margin-top: 0;
    margin: 0;
    width: 100% !important;
    max-width: none;
    border-radius: 0;
    height: 100dvh;
    max-height: 100dvh;
    padding: env(safe-area-inset-top) 0 0;
  }
  .booking-dialog .el-dialog__headerbtn {
    top: calc(env(safe-area-inset-top) + 7px);
    right: 6px;
  }
  .booking-dialog .el-dialog__body {
    flex: 1;
  }
  .booking-dialog .el-dialog__footer {
    padding-bottom: calc(10px + env(safe-area-inset-bottom, 0px));
  }
  .booking-dialog .book-form {
    gap: 14px;
  }
  .booking-dialog .book-scroll {
    padding-top: 13px;
  }
  .booking-dialog .book-title {
    min-height: 56px;
  }
  .booking-dialog .book-title h2 {
    font-size: 19px;
  }
  .book-depts {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 6px;
    margin-top: 10px;
  }
  .book-depts button {
    min-height: 42px;
    font-size: 14px;
    padding: 4px 1px;
    overflow-wrap: anywhere;
  }
  .book-week {
    gap: 4px;
  }
  .book-week button {
    font-size: 13px;
    min-height: 75px;
    padding: 5px 0;
    border-radius: 9px;
  }
  .book-week b {
    font-size: 14px;
  }
  .book-week small {
    font-size: 12px;
  }
  .book-results {
    grid-template-columns: 1fr;
    gap: 9px;
  }
  .book-doctor {
    padding: 14px;
    min-height: 79px;
  }
  .book-line .link,
  .booking-dialog .book-line label.only-free {
    min-height: 42px;
  }
  .book-slots {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 7px;
  }
  .book-slots button {
    font-size: 14px;
  }
  .book-confirm .primary {
    font-size: 15px;
    padding: 0 13px;
  }
  .booking-dialog .book-confirm small {
    font-size: 12px;
  }
  .book-selected {
    padding: 12px;
    gap: 9px;
  }
  .book-week {
    margin-bottom: -4px;
  }
}
@media (max-width: 480px) {
  .booking-dialog .book-title {
    gap: 8px;
    padding-right: 37px;
  }
  .book-step span {
    display: none;
  }
  .book-depts button {
    min-height: 44px;
  }
}
@media (max-width: 390px) {
  .book-confirm .book-footer-day {
    display: none;
  }
  .book-confirm .book-short-date {
    display: inline;
  }
}
@media (max-width: 365px) {
  .book-week {
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 4px;
  }
  .book-week button {
    min-height: 56px;
    padding: 3px 0;
    gap: 0;
    line-height: 1.2;
  }
  .book-depts {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .booking-dialog .book-title .large-type {
    padding-inline: 7px;
  }
  .book-slots {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 374px) {
  .booking-dialog.el-dialog {
    --book-pad: 12px;
  }
  .book-week {
    gap: 2px;
  }
  .book-week b {
    font-size: 13px;
  }
  .book-depts button {
    font-size: 13px;
  }
  .book-confirm b,
  .book-confirm .primary {
    font-size: 14px;
  }
  .book-slots button {
    font-size: 13px;
  }
  .book-doc-symbol {
    display: none;
  }
  .booking-dialog .book-who {
    padding: 10px;
  }
}
</style>

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AppointmentService {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    public static final String WALK_IN = "WALK_IN";
    // All times are local to the hospital (Asia/Shanghai). Each window lasts 30 minutes.
    private static final List<String> TIMES = List.of("08:00", "08:30", "09:00", "09:30", "10:00", "10:30",
            "11:00", "11:30", "13:30", "14:00", "14:30", "15:00", "15:30", "16:00", "16:30", "17:00");
    // No quota is different from an opened slot having been booked out.
    public record Slot(String code, int remaining, boolean elapsed, boolean offered) {}
    public record Availability(int id, String name, String department, String title, String room, int fee,
            int remaining, boolean suspended, List<Slot> slots) {}
    public record DayPlan(LocalDate day, List<Availability> doctors) {}
    public record Move(LocalDate day, String slot, int revision, Integer doctorId, Integer expectedFee) {}
    public record ChangeOfClinic(int doctorId, LocalDate day, boolean suspended, Integer substituteId,
            String reason, int revision) {}
    public record ClosureResult(int affected, int revision) {}
    public record RequestSlot(int doctorId, LocalDate day, String slot) {}
    record Exchange(Visit visit, Doctor target, int difference, Move move) {}
    private final BookingPool pool;
    private final RefundService refunds;

    private final RegisterMapper visits;
    private final ScheduleMapper schedules;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final boolean sample;

    void queueChanged() {
        events.publishEvent(new QueueEvents.Changed());
    }

    AppointmentService(RegisterMapper visits, ScheduleMapper schedules, SubmissionMapper submissions,
            AuditMapper audit, BookingPool pool, RefundService refunds, org.springframework.context.ApplicationEventPublisher events,
            @Value("${his.sample}") boolean sample) {
        this.pool = pool;
        this.refunds = refunds;
        this.visits = visits;
        this.schedules = schedules;
        this.submissions = submissions;
        this.audit = audit;
        this.sample = sample;
        this.events = events;
    }

    private boolean immediate(LocalTime now) {
        return sample || (!now.isBefore(LocalTime.of(7, 30)) && now.isBefore(LocalTime.of(17, 30)));
    }

    private static boolean morning(Visit v) {
        if (v.slotCode != null && !WALK_IN.equals(v.slotCode))
            return v.slotCode.compareTo("12:00") < 0;
        return v.walkInMorning != null ? v.walkInMorning == 1 : v.arrivedAt.getHour() < 12;
    }

    void rememberWalkIn(Visit v, LocalDateTime now) {
        if (WALK_IN.equals(v.slotCode))
            visits.rememberShift(v.id, now.getHour() < 12 ? 1 : 0);
    }

    public record ScheduleRow(@com.fasterxml.jackson.annotation.JsonUnwrapped Doctor doctor, int remaining,
            boolean temporaryClosure, Integer substituteId, int closureRevision, int reserved) {
        ScheduleRow(Doctor doctor, int remaining) {
            this(doctor,remaining,false,null,0,0);
        }
    }
    List<ScheduleRow> scheduleRows(LocalDate day) {
        var now = LocalDateTime.now();
        boolean open = !day.isBefore(now.toLocalDate()) && day.isBefore(now.toLocalDate().plusDays(7));
        List<ScheduleMapper.UsedSlot> used = open ? schedules.used(day) : List.of();
        var snapshot = pool.snapshot(day,now);
        return schedules.doctors(day).stream().map(d -> {
            var affected = snapshot.closure(d.id());
            int reserved = (int)snapshot.holds().stream().filter(h -> h.doctor()==d.id()).count();
            return new ScheduleRow(d, open ? available(d, day, now, used, null, snapshot, null).remaining() : 0,
                    affected.suspended(),affected.substituteId(),affected.revision(),reserved);
        }).toList();
    }

    private Availability available(
            Doctor d, LocalDate day, LocalDateTime now, List<ScheduleMapper.UsedSlot> used, Visit original,
            BookingPool.Snapshot snapshot, Long ownHold) {
        boolean sameDay = original != null && original.doctorId == d.id() && original.visitDay.equals(day);
        boolean closed = snapshot.closure(d.id()).suspended();
        int held = 0, heldAm = 0;
        Map<String,Integer> holds = new HashMap<>();
        for (var h : snapshot.holds()) {
            if (h.doctor() != d.id() || Objects.equals(ownHold, h.id())) continue;
            held++;
            if (h.slot().compareTo("12:00") < 0) heldAm++;
            holds.merge(h.slot(), 1, Integer::sum);
        }
        int dayFree = closed ? 0 : Math.max(0, d.quota() - d.booked() - held + (sameDay ? 1 : 0));
        boolean today = day.equals(now.toLocalDate());
        Map<String, Integer> counts = new HashMap<>();
        for (var row : used)
            if (row.doctorId() == d.id())
                counts.put(row.slot(), row.used());
        holds.forEach((slot,n) -> counts.merge(slot,n,Integer::sum));
        if (sameDay)
            counts.merge(original.slotCode, -1, Integer::sum);
        List<Slot> slots = new ArrayList<>();
        boolean split = d.morningQuota() != null;
        int am = split ? Math.min(d.quota(), d.morningQuota()) : 0, pm = d.quota() - am;
        int amFree = closed ? 0 : Math.max(0, am - d.morningBooked() - heldAm + (sameDay && morning(original) ? 1 : 0));
        int pmFree =
                closed ? 0 : Math.max(0, pm - (d.booked() - d.morningBooked()) - (held-heldAm) + (sameDay && !morning(original) ? 1 : 0));
        boolean isAM = now.getHour() < 12;
        boolean walkIn = today && immediate(now.toLocalTime());
        int liveFree = split ? (isAM ? amFree : pmFree) : dayFree;
        if (walkIn && (!split || (isAM ? am : pm) > 0))
            slots.add(new Slot(WALK_IN, liveFree, false, d.quota() > 0));
        // Walk-ins and timed visits share the daily limit. Each scheduled period has
        // its own ceiling as well. Do not sum remaining numbers across alternative choices.
        int total = 0, early = 0;
        for (int i = 0; i < TIMES.size(); i++) {
            String code = TIMES.get(i);
            LocalTime start = LocalTime.parse(code);
            boolean past = today && !now.toLocalTime().isBefore(start);
            int capacity = d.quota() / TIMES.size() + (i < d.quota() % TIMES.size() ? 1 : 0);
            if (split) {
                int pool = i < 8 ? am : pm;
                capacity = pool / 8 + (i % 8 < pool % 8 ? 1 : 0);
            }
            int room = split ? (i < 8 ? amFree : pmFree) : dayFree;
            int left = past ? 0 : Math.min(room, Math.max(0, capacity - counts.getOrDefault(code, 0)));
            total += left;
            if (i < 8)
                early += left;
            slots.add(new Slot(code, left, past, capacity > 0));
        }
        int free = walkIn ? dayFree : Math.min(total, dayFree);
        if (split) {
            int freeAM = walkIn && isAM ? amFree : Math.min(amFree, early);
            int freePM = walkIn && !isAM ? pmFree : Math.min(pmFree, total - early);
            free = Math.min(dayFree, freeAM + freePM);
        }
        return new Availability(
                d.id(), d.name(), d.department(), d.title(), d.room(), d.fee(), free, closed || d.quota() == 0, slots);
    }

    /** A single source for assisted lookup and the registration picker. */
    @Transactional(readOnly = true)
    public DayPlan onDay(LocalDate day) {
        return onDay(day, LocalDateTime.now(), null);
    }
    private DayPlan onDay(LocalDate day, LocalDateTime now, Visit original) {
        var used = schedules.used(day);
        var snapshot = pool.snapshot(day,now);
        var roster = schedules.doctors(day);
        String department = original == null ? null : findDoctor(roster,original.doctorId).department();
        return new DayPlan(day, roster.stream()
                .filter(d -> original == null || department.equals(d.department()))
                .map(d -> available(d, day, now, used, original, snapshot, null)).toList());
    }
    @Transactional(readOnly = true)
    public List<DayPlan> week(Actor actor, Long originalId) {
        Visit original = originalId == null ? null : ownedAppointment(actor, originalId, false);
        LocalDateTime now = LocalDateTime.now();
        return now.toLocalDate()
                .datesUntil(now.toLocalDate().plusDays(7))
                .map(day -> onDay(day, now, original))
                .toList();
    }

    private Visit ownedAppointment(Actor actor, long id, boolean lock) {
        actor.require(PATIENT, REG);
        Visit v = found(lock ? visits.lock(id) : visits.get(id));
        actor.checkVisit(v);
        check("BOOKED".equals(v.visitState) && !v.visitDay.isBefore(LocalDate.now()),
                "仅可改约未报到的有效预约");
        return v;
    }

    static String slot(Registration draft) {
        // Legacy window clients did not send a slot. Keep a deterministic fallback.
        if (draft.slot() == null)
            return draft.day().equals(LocalDate.now()) ? WALK_IN : TIMES.get(0);
        return draft.slot();
    }

    private static Doctor findDoctor(List<Doctor> doctors, int id) {
        return doctors.stream().filter(d -> d.id()==id).findFirst()
                .orElseThrow(() -> new Fault(409,"出诊信息已改变，请重新选择"));
    }

    void checkSlot(Doctor doctor, LocalDate day, String code, Visit original, Long waitId) {
        LocalDateTime now = LocalDateTime.now();
        check(day != null && !day.isBefore(now.toLocalDate()) && day.isBefore(now.toLocalDate().plusDays(7)),
                "请选择今天起七天内的号源");
        promote(doctor.id(),day,now);
        var snapshot = pool.snapshot(day,now);
        check(!snapshot.closure(doctor.id()).suspended(), "医生临时停诊，请选择其他医生或日期");
        if (waitId != null) check(snapshot.holds().stream().anyMatch(h -> h.id()==waitId),
                "候补保留时间已结束，未收款");
        var plan = available(doctor, day, now, schedules.used(day), original, snapshot, waitId);
        var chosen = plan.slots()
                             .stream()
                             .filter(x -> x.code().equals(code))
                             .findFirst()
                             .orElseThrow(() -> new Fault(409, "该时段不可预约，请重新选择"));
        check(chosen.offered(), "此时段未放号，请更换时段");
        check(!chosen.elapsed(), "该时段已开始，请重选时段");
        check(chosen.remaining() > 0, "所选时段已满或停诊，请更换时段");
    }

    static String label(String slot) {
        if (WALK_IN.equals(slot))
            return "当日现场号";
        return slot + "–" + LocalTime.parse(slot).plusMinutes(30);
    }

    static String arrival(Visit v, LocalDateTime now) {
        if (!"BOOKED".equals(v.visitState))
            return null;
        if (v.visitDay.isAfter(now.toLocalDate()))
            return "FUTURE";
        if (v.visitDay.isBefore(now.toLocalDate()))
            return "EXPIRED";
        if (WALK_IN.equals(v.slotCode))
            return "OPEN";
        LocalDateTime start = v.visitDay.atTime(LocalTime.parse(v.slotCode));
        if (now.isBefore(start.minusMinutes(30)))
            return "EARLY";
        if (!now.isBefore(start.plusMinutes(60)))
            return "LATE";
        return "OPEN";
    }

    public Visit enrich(Visit v) {
        v.arrivalStatus = arrival(v, LocalDateTime.now());
        if ("BOOKED".equals(v.visitState)) {
            var closure = pool.closure(v.doctorId,v.visitDay);
            if (closure.suspended()) {
                v.arrivalStatus = "SUSPENDED";
                v.substituteId = closure.substituteId();
            }
        }
        if (v.visitDay.equals(LocalDate.now()) && "WAITING".equals(v.visitState))
            v.ahead = visits.ahead(v);
        return v;
    }

    // Validate an exchange twice if a top-up is needed: before showing the wallet and
    // again under the same gate as the payment notification. Neither step frees the old seat.
    Exchange quoteExchange(Actor actor, long id, Move move) {
        Visit v = ownedAppointment(actor, id, true);
        check(v.bookingRevision == move.revision(), "预约已发生变化，请刷新后重试");
        LocalDate day = move.day();
        checkDay(day);
        int targetId = move.doctorId() == null ? v.doctorId : move.doctorId();
        boolean same = targetId == v.doctorId;
        check(!same || !day.equals(v.visitDay) || !Objects.equals(v.slotCode, move.slot()),
                "这是原预约，请选择其他时段或医生");
        List<Doctor> roster = schedules.doctors(day);
        Doctor from = findDoctor(roster,v.doctorId), target = findDoctor(roster,targetId);
        check(from.department().equals(target.department()), "改约只能选择同科室医生");
        check((same && v.registrationFee==target.fee() && move.expectedFee()==null)
                        || Objects.equals(move.expectedFee(),target.fee()), "挂号费已调整，请重新核对差额");
        if (!same || !day.equals(v.visitDay))
            check(visits.duplicate(v.patientId, target.id(), day)==0, "当天已有该医生的预约");
        checkSlot(target,day,move.slot(),v,null);
        return new Exchange(v,target,target.fee()-v.registrationFee,move);
    }

    @Transactional
    public Visit reschedule(Actor actor, long id, Move move) {
        submissions.gate();
        Exchange ex = quoteExchange(actor,id,move);
        check(ex.difference()<=0,"请先在模拟收银台补齐挂号差额");
        if (ex.difference()<0)
            refunds.registration(actor,id,ex.visit().registrationFee,-ex.difference(),"改约退差价");
        return exchange(actor,ex);
    }

    Visit exchange(Actor actor, Exchange ex) {
        Visit v = ex.visit();
        LocalDate before = v.visitDay;
        int previousDoctor = v.doctorId;
        String previous = before + " " + label(v.slotCode);
        if (!ex.move().day().equals(before))
            v.queueNo = visits.nextTicket(ex.move().day());
        v.visitDay = ex.move().day();
        v.slotCode = ex.move().slot();
        v.doctorId = ex.target().id();
        v.registrationFee = ex.target().fee();
        v.updatedAt = LocalDateTime.now();
        check(visits.moveSlot(v)==1 && visits.move(v)==1,"预约已发生变化");
        rememberWalkIn(v,v.updatedAt);
        pool.complete(v.patientId,v.doctorId,v.visitDay,null,v.updatedAt);
        String settlement = ex.difference()==0 ? "费用不变"
                : (ex.difference()>0 ? "已补 ¥" : "已退 ¥")
                        + java.math.BigDecimal.valueOf(Math.abs(ex.difference()),2);
        audit.event(v.id,actor.signature(),"改约 · " + previous + " → " + v.visitDay + " " + label(v.slotCode)
                + " " + ex.target().name() + " · " + settlement,v.updatedAt);
        promote(previousDoctor,before,v.updatedAt);
        if (previousDoctor!=v.doctorId || !before.equals(v.visitDay))
            promote(v.doctorId,v.visitDay,v.updatedAt);
        queueChanged();
        return enrich(found(visits.get(v.id)));
    }

    private void checkDay(LocalDate day) {
        check(day!=null && !day.isBefore(LocalDate.now()) && day.isBefore(LocalDate.now().plusDays(7)),
                "请选择今天起七天内的日期");
    }

    @Transactional
    public ClosureResult closure(Actor actor, ChangeOfClinic command) {
        actor.require(MANAGER);
        policy.guard(actor,"CLOSURE");
        checkDay(command.day());
        submissions.gate();
        LocalDate day = command.day();
        var now = LocalDateTime.now();
        int id = command.doctorId();
        var roster = schedules.doctors(day);
        var doctor = findDoctor(roster,id);
        var previous = pool.closure(id,day);
        check(previous.revision()==command.revision(),"排班已变更，请刷新后操作");
        boolean off = command.suspended();
        check(off!=previous.suspended(), "该停诊操作已处理");
        String reason = off ? required(command.reason(),80,"停诊原因") : "恢复出诊";
        Integer peerId = off ? command.substituteId() : null;
        String notice = off ? "临时停诊 · 可免费退号或改约其他时段" : "恢复出诊 · 请按预约时间报到";
        if (peerId!=null) {
            var peer = findDoctor(roster,peerId);
            check(peer.id()!=id && doctor.department().equals(peer.department()),"请指定另一位同科医生");
            check(peer.quota()>0 && !pool.closure(peerId,day).suspended(),"替诊医生当天未出诊");
            notice += " · 建议改约" + peer.name() + "医生";
        }
        var affected = pool.affected(id,day);
        pool.setClosure(id,day,off,peerId,reason,now);
        for (long visitId : affected) {
            var v = found(visits.lock(visitId));
            if (off && !"BOOKED".equals(v.visitState))
                pool.restoreBooking(v,now);
            audit.event(visitId,"门诊通知", day+" "+doctor.name()+"医生"+notice,now);
        }
        audit.event(null,actor.signature(),doctor.name()+" "+day+(off?" 停诊 · ":" · ")+reason
                +" · 通知 "+affected.size()+" 人",now);
        queueChanged();
        return new ClosureResult(affected.size(),previous.revision()+1);
    }

    private static void patientOnly(Actor actor) {
        if (actor.role()!=PATIENT) throw new Fault(403,"请在患者端选择就诊人");
    }

    @Transactional
    public BookingPool.Ticket join(Actor a, RequestSlot request) {
        patientOnly(a);
        checkDay(request.day());
        submissions.gate();
        LocalDate day = request.day();
        int id = request.doctorId();
        String code = required(request.slot(),12,"候补时段");
        check(TIMES.contains(code),"候补仅适用于指定时段");
        var now = LocalDateTime.now();
        promote(id,day,now);
        check(visits.duplicate(a.patientId(),id,day)==0,"当天已有该医生的预约");
        var plan = onDay(day,now,null).doctors().stream().filter(d -> d.id()==id)
                .findFirst().orElseThrow(() -> new Fault(409,"此医生未出诊"));
        check(!plan.suspended() && plan.slots().stream().anyMatch(s ->
                s.code().equals(code) && !s.elapsed() && s.offered() && s.remaining()==0),
                "只有已约满的开放时段可候补，有余号时请直接预约");
        return pool.join(a.patientId(),id,day,code,now);
    }

    @Transactional
    public void leave(Actor a, long id) {
        patientOnly(a);
        submissions.gate();
        var row = pool.owned(id,a.patientId());
        var now = LocalDateTime.now();
        pool.state(id,"CANCELLED",null,now);
        promote(row.doctor(),row.day(),now);
    }

    List<BookingPool.Ticket> tickets(Actor a) {
        patientOnly(a);
        return pool.list(a.patientId(),LocalDateTime.now());
    }

    void validateOffer(Actor a, Registration r) {
        if (r.waitId()==null) return;
        patientOnly(a);
        promote(r.doctorId(), r.day(), LocalDateTime.now());
        var h = pool.owned(r.waitId(),a.patientId());
        check("OFFERED".equals(h.state()) && h.expires()!=null && h.expires().isAfter(LocalDateTime.now()),
                "候补尚未轮到或已过期，未收款");
        check(h.day().equals(r.day()) && h.doctor()==r.doctorId() && h.slot().equals(slot(r)),
                "号源和候补通知不一致，请重新选择");
    }

    LocalDateTime checkoutDeadline(Actor actor, Registration draft, Move exchange, LocalDateTime normal) {
        if (draft == null && exchange == null) return normal;
        LocalDate day = draft == null ? exchange.day() : draft.day();
        String code = draft == null ? exchange.slot() : slot(draft);
        LocalDateTime limit = WALK_IN.equals(code) ? day.plusDays(1).atStartOfDay()
                : day.atTime(LocalTime.parse(code));
        if (draft != null && draft.waitId() != null) {
            var offer = pool.owned(draft.waitId(),actor.patientId());
            if (offer.expires() != null && offer.expires().isBefore(limit)) limit = offer.expires();
        }
        return normal.isBefore(limit) ? normal : limit;
    }

    void booked(Visit v, Long waitId) {
        pool.complete(v.patientId,v.doctorId,v.visitDay,waitId,v.updatedAt);
        promote(v.doctorId,v.visitDay,v.updatedAt);
    }

    void scheduleChanging(Schedule s, Doctor current) {
        if (current.quota()==s.quota() && Objects.equals(s.morningQuota(),current.morningQuota())) return;
        check(pool.snapshot(s.day(), LocalDateTime.now()).holds().stream().noneMatch(h -> h.doctor()==s.id()),
                "此排班有候补保留号，请待保留结束后再调整限额");
    }

    // Always issue in queue order. Recompute daily/shift and slot limits after each offer.
    void promote(int id, LocalDate day, LocalDateTime now) {
        var candidates = pool.waiting(id,day,now);
        if (candidates.isEmpty()) return;
        var d = schedules.doctors(day).stream().filter(x -> x.id()==id).findFirst().orElse(null);
        var snapshot = pool.snapshot(day,now);
        var used = schedules.used(day);
        for (var candidate : candidates) {
            var start = day.atTime(LocalTime.parse(candidate.slot()));
            if (!start.isAfter(now)) {
                pool.state(candidate.id(),"EXPIRED",null,now);
                continue;
            }
            if (d==null || d.quota()==0 || snapshot.closure(id).suspended()) {
                pool.state(candidate.id(),"STOPPED",null,now);
                continue;
            }
            if (visits.duplicate(candidate.patient(),id,day)>0) {
                pool.state(candidate.id(),"CANCELLED",null,now);
                continue;
            }
            var target = available(d,day,now,used,null,snapshot,null).slots().stream()
                    .filter(s -> candidate.slot().equals(s.code())).findFirst().orElse(null);
            if (target==null || !target.offered()) {
                pool.state(candidate.id(),"STOPPED",null,now);
                continue;
            }
            if (target.remaining()==0) continue;
            var deadline = now.plusMinutes(policy.holdMinutes()).withNano(0);
            if (start.isBefore(deadline)) deadline=start;
            pool.state(candidate.id(),"OFFERED",deadline,now);
            snapshot = pool.snapshot(day,now);
        }
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void releaseExpiredOffers() {
        var current = pool.pending();
        if (current.isEmpty()) return;
        submissions.gate();
        var now = LocalDateTime.now();
        for (var d : current) promote(d.doctorId(),d.day(),now);
    }

    // The ticket number is stable after payment. Queue order is assigned when the
    // patient actually arrives, so a future booking cannot occupy a waiting place.
    @Transactional
    public Visit checkIn(Actor actor, long id, int revision) {
        actor.require(PATIENT, REG);
        submissions.gate();
        Visit v = found(visits.lock(id));
        actor.checkVisit(v);
        check("BOOKED".equals(v.visitState), "当前就诊无需重复报到");
        check(v.bookingRevision == revision, "预约已变更，请核对后重新报到");
        LocalDateTime now = LocalDateTime.now();
        check(!pool.closure(v.doctorId, v.visitDay).suspended(), "医生临时停诊，请改约或退号");
        String status = arrival(v, now);
        check(!"FUTURE".equals(status), "请在就诊当天报到");
        check(!"EXPIRED".equals(status), "已过就诊日期，请联系挂号窗口");
        check(!"EARLY".equals(status), "请在预约开始前 30 分钟起报到");
        check(!"LATE".equals(status) || actor.may(REG), "已过自助报到时间，请到窗口办理");
        v.visitState = "WAITING";
        v.checkedInAt = v.updatedAt = now;
        v.queueRank = visits.nextRank(v.visitDay);
        check(visits.recordArrival(v) == 1, "预约异常，请联系窗口");
        visits.save(v);
        audit.event(
                id, actor.signature(), actor.may(REG) ? "窗口报到 · 进入候诊" : "到院报到 · 进入候诊", now);
        queueChanged();
        return enrich(v);
    }

    void requeue(Visit v) {
        if (v.slotCode == null) {
            v.slotCode = WALK_IN;
            v.channelName = "LEGACY";
            v.checkedInAt = v.arrivedAt;
            visits.booking(v);
        }
        v.skippedCount++;
        v.queueRank = visits.nextRank(v.visitDay);
        visits.recordArrival(v);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void closeUnreported() {
        LocalDate today = LocalDate.now();
        List<Long> candidates = visits.unreported(today);
        if (candidates.isEmpty())
            return;
        submissions.gate();
        for (long id : candidates) {
            Visit v = visits.lock(id);
            if (v == null || !Set.of("BOOKED", "WAITING", "CALLED").contains(v.visitState)
                    || !v.visitDay.isBefore(today))
                continue;
            // A patient already checked in must not be classified as a no-show.
            boolean absent = "BOOKED".equals(v.visitState);
            if (absent && pool.closure(v.doctorId,v.visitDay).suspended()) {
                Actor system = new Actor(ADMIN,"停诊退款",null,"SYSTEM",null,"",null,1);
                refunds.reverse(system,id,0,"停诊自动退款");
                v.visitState = "CANCELLED";
                v.endedAt = v.updatedAt = LocalDateTime.now();
                visits.save(v);
                audit.event(id, "门诊系统", "停诊未改约 · 已自动退号退款", v.updatedAt);
                continue;
            }
            v.visitState = absent ? "NO_SHOW" : "EXPIRED";
            v.endedAt = v.updatedAt = LocalDateTime.now();
            visits.save(v);
            audit.event(id, "门诊系统",
                    absent ? "预约未报到 · 退费请联系窗口" : "已报到未接诊 · 退费请联系窗口", v.updatedAt);
        }
    }
}

package cn.dongruan.his;

import cn.dongruan.his.common.*;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import java.time.*;
import java.util.*;
import java.security.SecureRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@Service
public class RegistrationService {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    private final SecureRandom random = new SecureRandom();
    static final BCryptPasswordEncoder PASSWORDS = new BCryptPasswordEncoder(12);

    private final AppointmentService appointments;
    private final RegisterMapper visits;
    private final ScheduleMapper schedule;
    private final PatientMapper patients;
    private final PatientIdentity identity;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;

    public RegistrationService(RegisterMapper visits, ScheduleMapper schedule, PatientMapper patients,
            SubmissionMapper submissions, AuditMapper audit, AppointmentService appointments, PatientIdentity identity) {
        this.identity = identity;
        this.appointments = appointments;
        this.visits = visits;
        this.schedule = schedule;
        this.patients = patients;
        this.submissions = submissions;
        this.audit = audit;
    }

    public record Ticket(Visit visit, String code) {}

    private Doctor doctor(int id, LocalDate day) {
        return schedule.doctors(day)
                .stream()
                .filter(d -> d.id() == id)
                .findFirst()
                .orElseThrow(() -> new Fault(404, "医生已停止出诊或不存在，请刷新后重新选择"));
    }

    private void checkDay(LocalDate day) {
        LocalDate now = LocalDate.now();
        check(day != null && !day.isBefore(now) && !day.isAfter(now.plusDays(6)), "可选择今天起七天内的日期");
    }

    @Transactional
    public void schedule(Actor a, Schedule s) {
        a.require(ADMIN, MANAGER);
        policy.guard(a,"SCHEDULE");
        checkDay(s.day());
        submissions.gate();
        Doctor d = doctor(s.id(), s.day());
        check(s.quota() != null && s.quota() >= d.booked() && s.quota() <= 150,
                "限额须在已挂号人数与 150 之间");
        check(s.previousRevision() == null || s.previousRevision() == d.scheduleRevision(),
                "该排班已经调整，请刷新后核对限额");
        if (s.morningQuota() != null) {
            check(s.morningQuota() >= d.morningBooked()
                            && s.quota() - s.morningQuota() >= d.booked() - d.morningBooked(),
                    "各时段限额不能低于该时段已挂号人数");
        }
        appointments.scheduleChanging(s,d);
        if (schedule.scheduled(s) == 0)
            schedule.schedule(s);
        else
            schedule.editSchedule(s);
        schedule.shift(s);
        appointments.promote(s.id(),s.day(),LocalDateTime.now());
        String split = s.morningQuota() == null
                ? " · 全天共享"
                : " · 上午 " + s.morningQuota() + "，下午 " + (s.quota() - s.morningQuota());
        audit.event(null, a.signature(), d.name() + " " + s.day() + " 号源设为 " + s.quota() + split,
                LocalDateTime.now());
    }

    private Long existingCard(Actor actor, Registration draft) {
        if (actor.role() == PATIENT) {
            if (draft.cardId() != null)
                actor.checkPatient(draft.cardId());
            return actor.patientId();
        }
        return draft.cardId();
    }

    String newCardDigest(Actor actor, Registration draft) {
        if (draft == null || existingCard(actor, draft) != null) return null;
        check(draft.age() != null, "请检查年龄");
        return identity.fingerprint(draft.idNumber(), draft.age(), draft.gender());
    }

    // Called with the admission gate held, both at checkout and just before settlement.
    Doctor registrationQuote(Actor a, Registration r, String digest) {
        a.require(REG, PATIENT);
        checkDay(r.day());
        Long existing = existingCard(a, r);
        if (existing == null) {
            identity.available(digest);
            PatientIdentity.cardName(r.realName());
            check(r.age() != null && r.age() >= 0 && r.age() <= 120, "请检查年龄");
            check("男".equals(r.gender()) || "女".equals(r.gender()), "请选择性别");
        } else {
            Patient holder = patients.patient(existing);
            check(holder != null
                            && (a.role() == PATIENT
                                    || holder.realName.equals(clean(r.realName(), 30, "姓名"))),
                    "就诊卡号与姓名不匹配，请核对后重试");
            check(visits.duplicate(existing, r.doctorId(), r.day()) == 0, "同日已有该医生的预约");
        }
        Doctor d = doctor(r.doctorId(), r.day());
        check(d.booked() < d.quota(), "号源已满，未收款，请更换日期或医生");
        check(r.expectedFee() == null || r.expectedFee() == d.fee(), "挂号费已调整，请刷新后核对");
        check((r.expectedDoctor() == null || d.name().equals(r.expectedDoctor()))
                        && (r.expectedDepartment() == null || d.department().equals(r.expectedDepartment())),
                "出诊信息已改变，请重新选择医生");
        appointments.validateOffer(a,r);
        appointments.checkSlot(d, r.day(), AppointmentService.slot(r), null, r.waitId());
        return d;
    }

    // Only the payment notification handler may create a paid visit.
    Ticket admit(Actor a, Registration r, Doctor d, String digest) {
        a.require(REG, PATIENT);
        checkDay(r.day());
        LocalDateTime now = LocalDateTime.now();
        String pin = "";
        Patient p = new Patient();
        Long existing = existingCard(a, r);
        if (existing == null) {
            p.realName = PatientIdentity.cardName(r.realName());
            check(r.age() != null && r.age() >= 0 && r.age() <= 120, "请检查年龄");
            check("男".equals(r.gender()) || "女".equals(r.gender()), "请选择性别");
            p.gender = r.gender();
            p.age = r.age();
            p.createdAt = now;
            pin = String.format(Locale.ROOT, "%08d", random.nextInt(100000000));
            p.pinDigest = PASSWORDS.encode(pin);
            patients.addPatient(p);
            identity.bind(p.id, digest);
        } else {
            p = found(patients.patient(existing));
        }

        Visit v = new Visit();
        v.patientId = p.id;
        v.doctorId = d.id();
        v.visitDay = r.day();
        v.queueNo = visits.nextTicket(v.visitDay);
        v.slotCode = AppointmentService.slot(r);
        v.channelName = a.role() == PATIENT ? "APP" : "WINDOW";
        v.registrationFee = d.fee();
        boolean present = a.may(REG) && AppointmentService.WALK_IN.equals(v.slotCode);
        v.visitState = present ? "WAITING" : "BOOKED";
        v.arrivedAt = v.updatedAt = now;
        if (present) {
            v.checkedInAt = now;
            v.queueRank = visits.nextRank(v.visitDay);
        }
        visits.add(v);
        visits.booking(v);
        appointments.rememberWalkIn(v, now);
        appointments.booked(v,r.waitId());
        audit.event(v.id, a.signature(), "挂号费已到账", now);
        audit.event(v.id, a.signature(), "挂号成功 · " + d.department(), now);
        audit.event(v.id, a.signature(),
                present ? "窗口报到 · 进入候诊"
                        : "预约成功 · " + v.visitDay + " " + AppointmentService.label(v.slotCode)
                                + " · 到院后请报到",
                now);
        if (present)
            appointments.queueChanged();
        return new Ticket(appointments.enrich(visits.get(v.id)), pin);
    }
}

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import static cn.dongruan.his.LoginSessions.digest;
import cn.dongruan.his.VisitCardMapper.Pass;
import cn.dongruan.his.common.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.List;
import java.util.Objects;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A pass grants no login. The first cashier to read it gets a different, session-bound proof. */
@RestController
@RequestMapping("/api/account/card")
public class VisitCardController {
    private static final int LIFETIME = 90;
    private static final String INVALID = "就诊码已使用、已撤销或已过期，请重新核验";
    private final Access access;
    private final LoginSessions sessions;
    private final HttpServletRequest request;
    private final VisitCardMapper passes;
    private final IdentityDirectory directory;
    private final PatientMapper patients;
    private final RegisterMapper visits;
    private final SubmissionMapper submissions;
    private final AppointmentService appointments;

    VisitCardController(Access access, LoginSessions sessions, HttpServletRequest request, VisitCardMapper passes,
            IdentityDirectory directory, PatientMapper patients, RegisterMapper visits,
            SubmissionMapper submissions, AppointmentService appointments) {
        this.access = access;
        this.sessions = sessions;
        this.request = request;
        this.passes = passes;
        this.directory = directory;
        this.patients = patients;
        this.visits = visits;
        this.submissions = submissions;
        this.appointments = appointments;
    }

    public record Issued(String code, long remainingSeconds) {}
    public record Code(String code) {}
    public record State(String state, long remainingSeconds) {}
    public record ReadInput(String code, Long card, String name, boolean confirmed) {}
    public record Option(long id, int revision, int queueNo, int doctorId, String slotCode, String arrivalStatus) {}
    public record Verification(String name, String number, boolean delegated, String proof,
            long remainingSeconds, List<Option> bookings) {}
    public record Cancel(String proof) {}
    public record Arrival(String proof, long visitId, int revision, boolean confirmed) {}
    public record Receipt(int queueNo, int doctorId) {}

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    private Access.Session requireRole(Role role) {
        Access.Session session = access.session(request);
        // Administrator privileges do not include receiving a patient's physical or electronic card.
        if (session.actor().role() != role)
            throw new Fault(403, role == REG ? "仅挂号收费员可核验就诊卡" : "仅患者可出示就诊码");
        return session;
    }

    private static String codeKey(String code) {
        if (code == null || !code.matches("DRC-[A-Za-z0-9_-]{32}"))
            throw new Fault(400, "请输入完整的电子就诊码");
        return digest(code);
    }

    @PostMapping("/issue")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Issued> issue() {
        var s = requireRole(PATIENT);
        access.limit("card-issue:" + s.actor().ownerId(), 15);
        sessions.lockActive(s);
        String code = "DRC-" + access.nonce(24);
        long expires = Math.min(now() + LIFETIME, s.until().getEpochSecond());
        passes.replace(s.id());
        passes.issue(new Pass(digest(code), s.actor().patientId(), s.id(), s.portal(), null, expires, 0));
        return new RestBean<>(new Issued(code, expires - now()));
    }

    @PostMapping("/status")
    public RestBean<State> status(@RequestBody Code input) {
        var s = requireRole(PATIENT);
        access.limit("card-state:" + s.id(), 45);
        Pass p = passes.status(s.id(), codeKey(input.code()));
        long remaining = p == null ? 0 : p.expiresSecond() - now();
        if (remaining <= 0)
            return new RestBean<>(new State("ENDED", 0));
        return new RestBean<>(new State(
                p.completed() == 1 ? "DONE" : p.readerKey() != null ? "READ" : "READY", remaining));
    }

    @PostMapping("/revoke")
    public RestBean<Boolean> revoke(@RequestBody Code input) {
        var s = requireRole(PATIENT);
        passes.revoke(s.id(), codeKey(input.code()));
        return new RestBean<>(true);
    }

    private boolean verifyIssuer(Pass p) {
        check(p != null && p.expiresSecond() > now(), INVALID);
        if (p.issuerKey() == null)
            return false; // In-person fallback: card number AND exact name checked by the cashier.
        var s = sessions.load(p.issuerKey(), p.issuerPortal());
        check(s != null && s.actor().role() == PATIENT && s.actor().patientId() == p.cardId(), INVALID);
        return !Objects.equals(s.actor().ownerId(), s.actor().patientId());
    }

    private Pass physical(ReadInput input, Access.Session cashier) {
        access.limit("card-manual:" + cashier.actor().account(), 12);
        check(input.confirmed() && input.card() != null && input.card() > 0, "请当面核对就诊卡号和姓名");
        String name = required(input.name(), 30, "就诊人姓名");
        Patient patient = patients.patient(input.card());
        check(patient != null && patient.realName.equals(name), "就诊卡号或姓名不正确，请重新核对");
        Pass p = new Pass(digest(access.nonce(24)), input.card(), null, null, null, now() + LIFETIME, 0);
        passes.issue(p);
        return p;
    }

    private static String maskedName(String name) {
        return name.codePointCount(0, name.length()) < 2 ? "＊" : name.substring(0, name.offsetByCodePoints(0, 1)) + "＊";
    }

    private static String maskedCard(long card) {
        String text = Long.toString(card);
        return "••••" + text.substring(Math.max(1, text.length() - 3));
    }

    @PostMapping("/read")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Verification> read(@RequestBody ReadInput input) {
        var cashier = requireRole(REG);
        access.limit("card-read:" + cashier.actor().account(), 40);
        sessions.lockActive(cashier);
        boolean manual = input.code() == null;
        check(manual || (input.card() == null && input.name() == null), "请仅选择一种读卡方式");
        Pass p = manual ? physical(input, cashier) : passes.lockUnused(codeKey(input.code()));
        boolean delegated = verifyIssuer(p);
        String proof = access.nonce(24);
        check(passes.read(p.codeKey(), cashier.id(), digest(proof), now()) == 1, INVALID);
        var patient = found(patients.patient(p.cardId()));
        LocalDateTime time = LocalDateTime.now();
        var bookings = passes.booked(p.cardId(), time.toLocalDate()).stream()
                .map(v -> new Option(v.id, v.bookingRevision, v.queueNo, v.doctorId, v.slotCode,
                        appointments.enrich(v).arrivalStatus))
                .toList();
        directory.log(cashier.actor().signature(), manual ? "窗口核验实体卡" : "窗口核验电子就诊码");
        return new RestBean<>(new Verification(maskedName(patient.realName), maskedCard(p.cardId()), delegated,
                proof, p.expiresSecond() - now(), bookings));
    }

    @PostMapping("/cancel")
    public RestBean<Boolean> cancel(@RequestBody Cancel input) {
        var cashier = requireRole(REG);
        passes.cancel(cashier.id(), digest(required(input.proof(), 32, "核验凭证")));
        return new RestBean<>(true);
    }

    @PostMapping("/check-in")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Receipt> checkIn(@RequestBody Arrival input) {
        var cashier = requireRole(REG);
        access.limit("card-arrive:" + cashier.actor().account(), 30);
        check(input.confirmed(), "请核对就诊人和预约，并确认本人已到院");
        String proof = digest(required(input.proof(), 32, "核验凭证"));
        submissions.gate();
        sessions.lockActive(cashier);
        Pass p = passes.lockProof(cashier.id(), proof);
        verifyIssuer(p);
        Visit v = visits.get(input.visitId());
        if (v == null || v.patientId != p.cardId())
            throw new Fault(403, "该预约不属于本次核验的就诊人");
        // Keep the existing time-window, version, queue order, audit and notification rules.
        Visit waiting = appointments.checkIn(cashier.actor(), v.id, input.revision());
        verifyIssuer(p);
        check(passes.complete(cashier.id(), proof, now()) == 1, INVALID);
        return new RestBean<>(new Receipt(waiting.queueNo, waiting.doctorId));
    }

    @Scheduled(fixedDelay = 60000)
    void expire() {
        passes.expire(now());
    }
}

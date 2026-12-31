package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import cn.dongruan.his.drugstore.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api")
public class Portal {
    private final Access access;
    private final HttpServletRequest request;
    private final PaymentService payments;
    private final RegistrationService registration;
    private final VisitService service;
    private final HelpDesk help;
    private final PatientPhone phones;

    public Portal(Access access, HttpServletRequest request, PaymentService payments,
            RegistrationService registration, VisitService service, HelpDesk help, PatientPhone phones) {
        this.phones = phones;
        this.access = access;
        this.request = request;
        this.payments = payments;
        this.registration = registration;
        this.service = service;
        this.help = help;
    }

    private Actor actor() {
        return access.current(request);
    }

    private RestBean<Object> ok(Object x) {
        return new RestBean<>(x);
    }

    @GetMapping("/hello")
    RestBean<Object> hello() {
        return ok(Map.of("application", "dongruan-his", "version", "4.1.0", "demo", access.demo, "sample", access.sample, "today",
                LocalDate.now(), "ai", help.enabled(), "phoneRecovery", phones.available(),
                "sampleEnrollment", phones.available()));
    }

    @PostMapping("/demo/{role}")
    RestBean<Object> demo(@PathVariable String role) {
        throw new Fault(403, "请使用独立账号登录");
    }

    @PostMapping("/login")
    // Serialize phone changes with login, while keeping rejected attempts in the audit trail.
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Fault.class)
    RestBean<Object> login(@RequestBody Login login) {
        return ok(access.login(login, request));
    }

    @PostMapping("/logout")
    RestBean<Object> logout() {
        payments.detach(access.logout(request));
        return ok(null);
    }

    @PostMapping("/visits")
    RestBean<Object> register(@RequestBody Registration r) {
        actor().require(REG, PATIENT);
        throw new Fault(409, "请先在模拟收银台支付挂号费");
    }

    public record Confirmation(Integer revision) {}

    @PostMapping("/visits/{id}/diagnosis")
    RestBean<Object> confirm(@PathVariable long id, @RequestBody Confirmation c) {
        service.confirmDiagnosis(actor(), id, c.revision());
        return ok(id);
    }

    @PostMapping("/visits/{id}/transition")
    RestBean<Object> transition(@PathVariable long id, @RequestBody Change c) {
        service.transition(actor(), id, c);
        return ok(id);
    }

    @PutMapping("/visits/{id}/note")
    RestBean<Object> note(@PathVariable long id, @RequestBody Note n,
            @RequestParam(required = false) Integer draftRevision) {
        service.saveNote(actor(), id, n, draftRevision);
        return ok(id);
    }

    @PostMapping("/visits/{id}/orders")
    RestBean<Object> create(@PathVariable long id, @RequestBody NewOrder o) {
        service.order(actor(), id, o);
        return ok(id);
    }

    @PostMapping("/visits/{id}/orders/{line}")
    RestBean<Object> process(@PathVariable long id, @PathVariable long line, @RequestBody Change c) {
        service.process(actor(), id, line, c);
        return ok(id);
    }

    @PutMapping("/schedule")
    RestBean<Object> schedule(@RequestBody Schedule s) {
        registration.schedule(actor(), s);
        return ok(s);
    }

    @PostMapping("/help")
    RestBean<Object> answer(@RequestBody Question q) {
        var session = access.session(request);
        Actor a = session.actor();
        access.limit("help:" + a.account() + ":" + a.patientId(), 18);
        return ok(help.tracked(required(q.question(), 240, "问题"), session, q.useModel(), q.healthConsent()));
    }
}

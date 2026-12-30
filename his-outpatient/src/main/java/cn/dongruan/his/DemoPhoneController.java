package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.PATIENT;
import cn.dongruan.his.common.RestBean;
import cn.dongruan.his.PatientPhone.Binding;
import cn.dongruan.his.WindowCodes.Target;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Simulated phone verification for enrollment and password reset only. Never grants a login. */
@RestController
@RequestMapping("/api/account/phone")
public class DemoPhoneController {
    private final Access access;
    private final LoginSessions sessions;
    private final IdentityDirectory directory;
    private final PatientIdentity identity;
    private final CardSecurity security;
    private final PatientPhone phones;
    private final WindowCodes codes;
    private final HttpServletRequest request;

    DemoPhoneController(Access access, LoginSessions sessions, IdentityDirectory directory, PatientIdentity identity,
            CardSecurity security, PatientPhone phones, WindowCodes codes, HttpServletRequest request) {
        this.access = access;
        this.sessions = sessions;
        this.directory = directory;
        this.identity = identity;
        this.security = security;
        this.phones = phones;
        this.codes = codes;
        this.request = request;
    }

    public record ResetInput(String mobile, String code, String password) {
        @Override public String toString() { return "ResetInput[redacted]"; }
    }
    public record BindInput(String mobile, String code, String password, String binding,
            boolean confirmed) {
        @Override public String toString() { return "BindInput[redacted]"; }
    }
    public record UnbindInput(String password, String binding, boolean confirmed) {
        @Override public String toString() { return "UnbindInput[redacted]"; }
    }
    public record Status(String masked, String binding) {}

    private Access.Session owner() {
        phones.requirePortal();
        var s = access.session(request);
        if (s.actor().role() != PATIENT || !s.actor().ownerId().equals(s.actor().patientId()))
            throw new Fault(403, "请切回本人就诊卡管理手机号");
        return s;
    }

    private String binding(Access.Session s, Binding current) {
        // Even an unbound card gets an opaque form handle tied to this owner session.
        return LoginSessions.digest("phone-form:" + s.id() + ":" + (current == null ? "" : current.ref()));
    }

    private RestBean<Status> status(Access.Session s, Binding b) {
        return new RestBean<>(new Status(b == null ? "" : b.masked(), binding(s, b)));
    }

    @GetMapping
    public RestBean<Status> status() {
        var s = owner();
        return status(s, phones.current(s.actor().ownerId()));
    }

    private Binding verifyOwner(Access.Session s, String password, String previous, boolean confirmed) {
        var a = s.actor();
        access.limit("secret:" + a.account(), 6);
        check(confirmed, "请确认正在管理本人的模拟手机号");
        security.lock(a.ownerId());
        sessions.lockActive(s);
        if (!a.equals(directory.authenticate(a.account(), required(password, 72, "本人就诊卡密码"))))
            throw new Fault(403, "本人就诊卡密码不正确");
        Binding actual = phones.current(a.ownerId());
        check(binding(s, actual).equals(previous), "绑定信息已变化，请刷新后再操作");
        return actual;
    }

    @PostMapping("/bind")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Status> bind(@RequestBody BindInput input) {
        var s = owner();
        String key = identity.mobileKey(input.mobile());
        Binding prior = verifyOwner(s, input.password(), input.binding(), input.confirmed());
        codes.consume(Target.binding(s.actor().ownerId(), s.actor().revision(), prior, key), input.code());
        Binding updated = phones.store(s.actor().ownerId(), input.mobile(), key, prior);
        sessions.endOtherLogins(s);
        directory.log(s.actor().signature(), prior == null ? "绑定找回密码手机号" : "换绑找回密码手机号");
        return status(s, updated);
    }

    @PostMapping("/unbind")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Status> unbind(@RequestBody UnbindInput input) {
        var s = owner();
        Binding b = verifyOwner(s, input.password(), input.binding(), input.confirmed());
        check(b != null, "当前就诊卡未绑定手机号");
        phones.remove(b);
        sessions.endOtherLogins(s);
        directory.log(s.actor().signature(), "解绑找回密码手机号");
        return status(s, null);
    }

    @PostMapping("/reset-password")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> resetPassword(@RequestBody ResetInput input) {
        phones.requirePortal();
        access.limit("phone-reset:" + request.getRemoteAddr(), 15);
        String key = identity.mobileKey(input.mobile());
        access.limit("phone-verify:" + key, 12);
        IdentityDirectory.validatePassword(input.password());
        Binding b = phones.forReset(key);
        security.lock(b.card());
        if (!b.equals(phones.forReset(key))) throw WindowCodes.invalid();
        codes.consume(Target.reset(b, key), input.code());
        security.reset(b.card(), input.password());
        directory.log("就诊卡 " + b.card(), "通过窗口核验和模拟手机号重置密码并撤回家庭授权");
        return new RestBean<>(Map.of("card", b.card()));
    }
}

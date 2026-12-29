package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.PATIENT;
import cn.dongruan.his.common.RestBean;
import cn.dongruan.his.PatientPhone.Binding;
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
    private final DemoSms sms;
    private final HttpServletRequest request;

    DemoPhoneController(Access access, LoginSessions sessions, IdentityDirectory directory, PatientIdentity identity,
            CardSecurity security, PatientPhone phones, DemoSms sms, HttpServletRequest request) {
        this.access = access;
        this.sessions = sessions;
        this.directory = directory;
        this.identity = identity;
        this.security = security;
        this.phones = phones;
        this.sms = sms;
        this.request = request;
    }

    public record NumberInput(String mobile) {
        @Override public String toString() { return "NumberInput[redacted]"; }
    }
    public record ResetInput(String mobile, String challenge, String code, String password) {
        @Override public String toString() { return "ResetInput[redacted]"; }
    }
    public record BindInput(String mobile, String challenge, String code, String password, String binding,
            boolean confirmed) {
        @Override public String toString() { return "BindInput[redacted]"; }
    }
    public record UnbindInput(String password, String binding, boolean confirmed) {
        @Override public String toString() { return "UnbindInput[redacted]"; }
    }
    public record Status(String masked, String binding, boolean trusted) {}

    private Access.Session owner() {
        phones.requirePortal();
        var s = access.session(request);
        if (s.actor().role() != PATIENT || !s.actor().ownerId().equals(s.actor().patientId()))
            throw new Fault(403, "请切回本人就诊卡管理手机号");
        return s;
    }

    private RestBean<Status> status(Binding b) {
        return new RestBean<>(b == null ? new Status("", "", false) : new Status(b.masked(), b.ref(), phones.trusted(b)));
    }

    @GetMapping
    public RestBean<Status> status() {
        return status(phones.current(owner().actor().ownerId()));
    }

    private String sendKey(NumberInput input) {
        phones.requirePortal();
        access.limit("sms-send:" + request.getRemoteAddr(), 18);
        String key = identity.mobileKey(input.mobile());
        access.limit("sms-number:" + key, 5);
        return key;
    }

    @PostMapping("/register-code")
    public RestBean<DemoSms.Message> registerCode(@RequestBody NumberInput input) {
        String key = sendKey(input);
        return new RestBean<>(sms.issue("register:" + key, key));
    }

    @PostMapping("/bind-code")
    public RestBean<DemoSms.Message> bindCode(@RequestBody NumberInput input) {
        var s = owner();
        access.limit("sms-bind:" + s.actor().ownerId(), 5);
        String key = sendKey(input);
        var prior = phones.current(s.actor().ownerId());
        return new RestBean<>(sms.issue(bindSubject(s, prior), key));
    }

    private String bindSubject(Access.Session s, Binding prior) {
        return "bind:" + s.id() + ":" + (prior == null ? "" : prior.ref());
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
        check((actual == null ? "" : actual.ref()).equals(previous), "绑定信息已变化，请刷新后再操作");
        return actual;
    }

    @PostMapping("/bind")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Status> bind(@RequestBody BindInput input) {
        var s = owner();
        String key = identity.mobileKey(input.mobile());
        Binding prior = verifyOwner(s, input.password(), input.binding(), input.confirmed());
        sms.consume(bindSubject(s, prior), key, input.challenge(), input.code());
        Binding updated = phones.store(s.actor().ownerId(), input.mobile(), key, prior);
        sessions.endOtherLogins(s);
        directory.log(s.actor().signature(), prior == null ? "绑定找回密码手机号" : "换绑找回密码手机号");
        return new RestBean<>(new Status(updated.masked(), updated.ref(), true));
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
        return status(null);
    }

    private String resetSubject(Binding b) {
        return "reset:" + b.ref() + ":" + b.revision();
    }

    @PostMapping("/reset-code")
    public RestBean<DemoSms.Message> resetCode(@RequestBody NumberInput input) {
        String key = sendKey(input);
        return new RestBean<>(sms.issue(resetSubject(phones.handset(key)), key));
    }

    @PostMapping("/reset-password")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Object> resetPassword(@RequestBody ResetInput input) {
        phones.requirePortal();
        access.limit("sms-reset:" + request.getRemoteAddr(), 15);
        String key = identity.mobileKey(input.mobile());
        Binding b = phones.handset(key);
        access.limit("sms-verify:" + key, 12);
        security.lock(b.card());
        check(b.equals(phones.handset(key)), "绑定信息已变化，请重新获取模拟验证码");
        sms.consume(resetSubject(b), key, input.challenge(), input.code());
        security.reset(b.card(), input.password());
        directory.log("就诊卡 " + b.card(), "通过模拟手机号重置密码并撤回家庭授权");
        return new RestBean<>(Map.of("card", b.card()));
    }
}

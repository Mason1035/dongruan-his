package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import static cn.dongruan.his.RegistrationService.PASSWORDS;
import cn.dongruan.his.WindowCodes.Target;
import cn.dongruan.his.common.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;

@RestController
@RequestMapping("/api/account")
public class AccountController {
    private final Access access;
    private final CardSecurity security;
    private final PatientPhone phones;
    private final PatientIdentity identity;
    private final WindowCodes codes;
    private final LoginSessions sessions;
    private final PatientMapper patients;
    private final IdentityDirectory directory;
    private final HttpServletRequest request;
    private final PaymentService payments;
    private final JdbcTemplate db;
    private final SubmissionMapper submissions;
    private final Map<String, Invitation> invites = new ConcurrentHashMap<>();

    AccountController(Access access, PatientMapper patients, IdentityDirectory directory,
            HttpServletRequest request, PaymentService payments, JdbcTemplate db,
            SubmissionMapper submissions, LoginSessions sessions, PatientIdentity identity,
            CardSecurity security, PatientPhone phones, WindowCodes codes) {
        this.codes = codes;
        this.security = security;
        this.phones = phones;
        this.identity = identity;
        this.sessions = sessions;
        this.access = access;
        this.patients = patients;
        this.directory = directory;
        this.request = request;
        this.payments = payments;
        this.db = db;
        this.submissions = submissions;
    }

    public record SignUp(String name, String gender, Integer age, String password, boolean confirmed,
            @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY)
            String idNumber, String mobile, String code, boolean simulated) {
        @Override public String toString() { return "SignUp[redacted]"; }
    }
    public record SampleRequest(String name, String idNumber, Integer age, String gender, String mobile) {
        @Override public String toString() { return "SampleRequest[redacted]"; }
    }
    public record Verification(String purpose, String name, Long card, String idNumber, Integer age,
            String gender, String mobile, boolean confirmed) {
        @Override public String toString() { return "Verification[redacted]"; }
    }
    public record ChangeSecret(String original, String password) {
        @Override public String toString() { return "ChangeSecret[redacted]"; }
    }
    public record Link(String code) {}
    public record Reissue(long card, String name, String reason, boolean confirmed, String requestKey,
            String password) {
        @Override public String toString() { return "Reissue[redacted]"; }
    }
    public record Member(long card) {}
    public record Card(long id, String name) {}
    private record Invitation(long member, Instant expires, int revision) {}

    private Actor owner() {
        Actor a = access.current(request);
        if (a.role() != PATIENT || !a.patientId().equals(a.ownerId()))
            throw new Fault(403, "请使用本人就诊卡管理授权");
        return a;
    }

    private RestBean<Object> ok(Object o) {
        return new RestBean<>(o);
    }

    // The staff member verifies the person and the requested operation at the counter.
    // Only the counter can approve verified aliases, changes to a binding or a password reset.
    @PostMapping("/window-code")
    @Transactional
    public RestBean<WindowCodes.Issued> issue(@RequestBody Verification form) {
        Actor staff = access.current(request);
        boolean register = "register".equals(form.purpose());
        staff.require(register ? REG : ADMIN);
        access.limit("window-code:" + staff.account(), 20);
        check(form.confirmed(), "请先当面核验本人身份及办理事项");
        String name = PatientIdentity.cardName(form.name());
        Target target;
        String action;
        if (register) {
            String digest = identity.fingerprint(form.idNumber(), form.age(), form.gender());
            identity.available(digest);
            target = Target.registration(digest, name, phones.optionalKey(form.mobile()));
            action = "自助建卡";
        } else {
            boolean reset = "reset".equals(form.purpose());
            check(reset || "bind".equals(form.purpose()), "请选择办理事项");
            check(form.card() != null && form.card() > 0, "请核对就诊卡号");
            long card = form.card();
            security.lock(card);
            check(name.equals(db.queryForObject("SELECT real_name FROM patient WHERE id=?", String.class, card)),
                    "姓名与卡号不匹配，请重新核对");
            String key = phones.optionalKey(form.mobile());
            check(!key.isEmpty(), "请填写模拟手机号");
            var prior = phones.current(card);
            if (reset) {
                check(prior != null && prior.equals(phones.forReset(key)), "请核对原卡的绑定手机号");
                target = Target.reset(prior, key);
            } else {
                target = Target.binding(card, directory.version(card), prior, key);
            }
            action = reset ? "找回密码" : "绑定手机号";
        }
        directory.log(staff.signature(), "当面核验并签发核验码 · " + action);
        return new RestBean<>(codes.issue(target));
    }

    private void requireSamplePortal() {
        if (!phones.available() || !"patient".equals(request.getHeader("X-Portal"))
                || "cross-site".equals(request.getHeader("Sec-Fetch-Site")))
            throw new Fault(403, "仅限教学环境的患者端模拟建卡");
    }

    @PostMapping("/sample-card-code")
    public RestBean<WindowCodes.Issued> sampleCardCode(@RequestBody SampleRequest form) {
        requireSamplePortal();
        // The previous patient page posted {} regardless of what the user typed.
        if (form.name() == null && form.idNumber() == null && form.mobile() == null
                && form.age() == null && form.gender() == null)
            throw new Fault(400, "建卡页面已更新。请刷新页面，重新填写资料后，在「建卡核验码」旁点击「获取模拟验证码」。");
        String name = PatientIdentity.cardName(form.name());
        String digest = identity.fingerprint(form.idNumber(), form.age(), form.gender());
        String phoneKey = identity.mobileKey(form.mobile());
        // Never return the submitted fields, a card, or the registration status of either number.
        return new RestBean<>(codes.issue(Target.sample(digest, name, phoneKey),
                () -> access.limit("sample-card:" + Access.enrollmentClient(request), 10)));
    }

    @PostMapping("/register")
    @Transactional
    public RestBean<Object> register(@RequestBody SignUp form) {
        access.limit("register:" + Access.enrollmentClient(request), 10);
        check(form.confirmed(), "请确认使用模拟身份");
        if (form.simulated()) requireSamplePortal();
        Patient p = new Patient();
        p.realName = PatientIdentity.cardName(form.name());
        String digest = identity.fingerprint(form.idNumber(), form.age(), form.gender());
        String phoneKey = form.simulated() ? identity.mobileKey(form.mobile()) : phones.optionalKey(form.mobile());
        if (!form.simulated() && !phoneKey.isEmpty()) phones.requirePortal();
        String password = IdentityDirectory.validatePassword(form.password());
        if (form.simulated()) {
            try {
                codes.consume(Target.sample(digest, p.realName, phoneKey), form.code());
            } catch (Fault invalid) {
                throw new Fault(403, "模拟验证码有误或已失效，请重新获取");
            }
        } else {
            codes.consume(Target.registration(digest, p.realName, phoneKey), form.code());
        }
        p.age = form.age();
        p.gender = form.gender();
        p.createdAt = LocalDateTime.now();
        p.pinDigest = PASSWORDS.encode(password);
        submissions.gate();
        if (form.simulated()) {
            identity.checkSampleAliases(digest, phoneKey);
            digest = identity.sampleAlias(digest);
            phoneKey = identity.sampleAlias(phoneKey);
        } else {
            identity.available(digest);
        }
        patients.addPatient(p);
        identity.bind(p.id, digest);
        security.initialize(p.id);
        String masked = phoneKey.isEmpty() ? "" : phones.store(p.id, form.mobile(), phoneKey, null).masked();
        directory.log("就诊卡 " + p.id, form.simulated() ? "自助建卡 · 自填资料及模拟手机号"
                : masked.isEmpty() ? "自助建卡 · 窗口已核验" : "自助建卡 · 绑定找回密码手机号");
        return ok(masked.isEmpty() ? Map.of("card", p.id) : Map.of("card", p.id, "masked", masked));
    }

    // Reissue credentials in person. The immutable clinical identifier and all past records stay put.
    @PostMapping("/reissue")
    @Transactional
    public RestBean<Object> reissue(@RequestBody Reissue form) {
        Actor a = access.current(request);
        a.require(ADMIN);
        access.limit("reissue:" + a.account(), 8);
        String name = required(form.name(), 30, "姓名");
        String reason = required(form.reason(), 20, "补发原因");
        check(form.card() > 0 && form.confirmed()
                        && Set.of("无法使用绑定手机号", "凭据疑似泄露", "窗口补卡").contains(reason),
                "请当面核对就诊人和补发原因");
        submissions.gate();
        submissions.claim(required(form.requestKey(), 80, "请求编号"));
        security.lock(form.card());
        String actual = db.queryForObject("SELECT real_name FROM patient WHERE id=?", String.class, form.card());
        check(name.equals(actual), "姓名与卡号不匹配，请重新核对");
        security.reset(form.card(), form.password());
        db.update("DELETE FROM demo_phone WHERE card_id=?", form.card());
        directory.log(a.signature(), "补发就诊凭据 · 卡号 " + form.card() + " · " + reason);
        return ok(Map.of("card", form.card()));
    }

    @PostMapping("/password")
    @Transactional
    public RestBean<Object> password(@RequestBody ChangeSecret change) {
        Actor a = access.current(request);
        access.limit("secret:" + a.account(), 6);
        String currentHash = null;
        if (a.role() == PATIENT) {
            owner();
            security.lock(a.patientId());
            currentHash = db.queryForObject(
                    "SELECT pin_digest FROM patient WHERE id=? FOR UPDATE", String.class, a.patientId());
        }
        String previous = required(change.original(), 72, "原密码");
        Actor verified = directory.authenticate(a.account(), previous);
        if (verified == null || !verified.equals(a)
                || (currentHash != null && !PASSWORDS.matches(previous, currentHash)))
            throw new Fault(403, "原密码不正确");
        check(!previous.equals(clean(change.password(), 72, "新密码")), "请使用其他密码");
        String digest = IdentityDirectory.password(change.password());
        directory.log(a.signature(), "修改密码");
        if (a.role() == PATIENT) {
            check(db.update("UPDATE patient SET pin_digest=? WHERE id=? AND pin_digest=?", digest,
                          a.patientId(), currentHash)
                            == 1,
                    "卡片已变更");
            security.rotate(a.patientId());
            return ok(true);
        }
        check(db.update("UPDATE staff_account SET secret_hash=?,revision=revision+1 WHERE staff_no=? AND "
                        + "revision=?",
                      digest, a.account(), a.revision())
                        == 1,
                "账号已更新");
        return ok(true);
    }

    @GetMapping("/family")
    public RestBean<Object> family() {
        Actor a = access.current(request);
        if (a.role() != PATIENT)
            throw new Fault(403, "仅患者可访问");
        var cards =
                db.query("""
             SELECT id,real_name FROM patient WHERE id=? OR id IN
             (SELECT member_id FROM family_grant WHERE owner_id=?) ORDER BY id
             """, (rs, n) -> new Card(rs.getLong(1), rs.getString(2)), a.ownerId(), a.ownerId());
        var trustees = db.query("""
             SELECT id,real_name FROM patient WHERE id IN
             (SELECT owner_id FROM family_grant WHERE member_id=?) ORDER BY id
             """, (rs, n) -> new Card(rs.getLong(1), rs.getString(2)), a.ownerId());
        return ok(Map.of("cards", cards, "trustees", trustees));
    }

    @Scheduled(fixedDelay = 60000)
    void cleanup() {
        invites.values().removeIf(i -> !i.expires().isAfter(Instant.now()));
    }

    @PostMapping("/invite")
    public RestBean<Object> invite() {
        Actor a = owner();
        access.limit("invite:" + a.account(), 4);
        String code = access.nonce(12);
        invites.values().removeIf(i -> i.member() == a.patientId());
        invites.put(code, new Invitation(a.patientId(), Instant.now().plusSeconds(300), a.revision()));
        return ok(code);
    }

    @PostMapping("/link")
    @Transactional
    public RestBean<Object> link(@RequestBody Link input) {
        Actor a = owner();
        access.limit("link:" + a.account(), 8);
        var invite = invites.remove(required(input.code(), 32, "家人授权码"));
        check(invite != null && invite.expires().isAfter(Instant.now()) && invite.member() != a.ownerId(),
                "请核对家人授权码或重新生成");
        long member = invite.member();
        // Lock both cards in the same order as other link requests. A credential rotation
        // concurrent with the invitation must not resurrect a revoked grant.
        for (long card : new long[] {Math.min(member, a.ownerId()), Math.max(member, a.ownerId())}) {
            var revisions = db.queryForList(
                    "SELECT revision FROM card_security WHERE card_id=? FOR UPDATE", Integer.class, card);
            int expected = card == member ? invite.revision() : a.revision();
            check((revisions.isEmpty() ? 0 : revisions.get(0)) == expected, "授权已失效");
        }
        db.update("INSERT INTO family_grant VALUES(?,?,CURRENT_TIMESTAMP)", a.ownerId(), member);
        directory.log(a.signature(), "绑定家人卡 " + member);
        return ok(true);
    }

    @DeleteMapping("/family/{card}")
    @Transactional
    public RestBean<Object> revoke(
            @PathVariable long card, @RequestParam(defaultValue = "false") boolean trustee) {
        Actor a = owner();
        db.update("DELETE FROM family_grant WHERE owner_id=? AND member_id=?", trustee ? card : a.ownerId(),
                trustee ? a.ownerId() : card);
        access.revokeDelegation(trustee ? card : a.ownerId(), trustee ? a.ownerId() : card);
        directory.log(a.signature(), "解除家庭授权 " + card);
        return ok(true);
    }

    @PostMapping("/switch")
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public RestBean<Object> select(@RequestBody Member input) {
        var session = access.session(request);
        Actor a = session.actor();
        if (a.role() != PATIENT)
            throw new Fault(403, "仅患者可访问");
        if (!a.ownerId().equals(input.card())
                && db.queryForList("SELECT member_id FROM family_grant WHERE owner_id=? AND member_id=? FOR UPDATE",
                           Long.class, a.ownerId(), input.card()).isEmpty())
            throw new Fault(403, "未获得该就诊人授权");
        // Match the grant -> session order used on revocation. The same old tab
        // can only rotate its session once, even when two cards are tapped at once.
        sessions.lockActive(session);
        Actor next = directory.patient(a.ownerId(), found(patients.patient(input.card())), a.revision());
        payments.detach(access.logout(request));
        directory.log(a.signature(), "切换就诊卡 " + input.card());
        return ok(access.grant(next, request));
    }
}

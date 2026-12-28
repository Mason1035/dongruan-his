package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.PATIENT;
import static cn.dongruan.his.LoginSessions.digest;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A simulated handset is the browser enrolled by the card owner, never just a number. */
@RestController
@RequestMapping("/api/account/phone")
public class DemoPhoneController {
    private static final Set<String> LOCAL = Set.of("127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1", "localhost");
    private final Access access;
    private final LoginSessions sessions;
    private final IdentityDirectory directory;
    private final JdbcTemplate db;
    private final DemoSms sms;
    private final HttpServletRequest request;
    private final HttpServletResponse response;
    // The local database and this random lookup salt have the same lifetime.
    private final String salt;

    DemoPhoneController(Access access, LoginSessions sessions, IdentityDirectory directory, JdbcTemplate db,
            DemoSms sms, HttpServletRequest request, HttpServletResponse response) {
        this.access = access;
        this.sessions = sessions;
        this.directory = directory;
        this.db = db;
        this.sms = sms;
        this.request = request;
        this.response = response;
        this.salt = access.nonce(32);
    }

    public record NumberInput(String mobile) {}
    public record LoginInput(String mobile, String challenge, String code) {}
    public record BindInput(String mobile, String challenge, String code, String password, String binding,
            boolean confirmed) {}
    public record UnbindInput(String password, String binding, boolean confirmed) {}
    public record Status(String masked, String binding, boolean trusted) {}
    private record Binding(long card, String masked, String ref, String handset) {}
    private static final RowMapper<Binding> BINDING = (rs, n) -> new Binding(rs.getLong("card_id"),
            rs.getString("masked_phone"), rs.getString("binding_ref"), rs.getString("handset_key"));

    private void localOnly() {
        if (!access.demo || !"patient".equals(request.getHeader("X-Portal"))
                || !LOCAL.contains(request.getRemoteAddr()) || !LOCAL.contains(request.getServerName())
                || "cross-site".equals(request.getHeader("Sec-Fetch-Site")))
            throw new Fault(403, "模拟短信仅对本机实训的患者入口开放");
    }

    private Access.Session owner() {
        localOnly();
        var s = access.session(request);
        if (s.actor().role() != PATIENT || !s.actor().ownerId().equals(s.actor().patientId()))
            throw new Fault(403, "请切回本人就诊卡管理手机号");
        return s;
    }

    private String mobile(String value) {
        if (value == null || !value.matches("1[3-9][0-9]{9}"))
            throw new Fault(400, "请输入 11 位模拟手机号");
        return value;
    }

    private Binding current(long card) {
        return db.query("SELECT * FROM demo_phone WHERE card_id=?", BINDING, card)
                .stream().findFirst().orElse(null);
    }

    private boolean trusted(Binding binding) {
        if (request.getCookies() != null)
            for (Cookie cookie : request.getCookies())
                if (("dr_phone_" + binding.ref()).equals(cookie.getName())
                        && binding.handset().equals(digest(cookie.getValue())))
                    return true;
        return false;
    }

    private void handsetCookie(String ref, String secret) {
        response.addHeader("Set-Cookie", ResponseCookie.from("dr_phone_" + ref, secret)
                .httpOnly(true).sameSite("Strict").secure(request.isSecure())
                .path("/api/account/phone").maxAge(secret.isEmpty() ? 0 : 86400).build().toString());
    }

    @GetMapping
    public RestBean<Status> status() {
        Binding b = current(owner().actor().ownerId());
        return new RestBean<>(b == null ? new Status("", "", false) : new Status(b.masked(), b.ref(), trusted(b)));
    }

    private RestBean<DemoSms.Message> send(String subject, String key) {
        access.limit("sms-number:" + key, 5);
        return new RestBean<>(sms.issue(subject, key));
    }

    @PostMapping("/bind-code")
    public RestBean<DemoSms.Message> bindCode(@RequestBody NumberInput input) {
        var s = owner();
        access.limit("sms-send:" + request.getRemoteAddr(), 18);
        access.limit("sms-bind:" + s.actor().ownerId(), 5);
        return send("bind:" + s.id(), digest(salt + mobile(input.mobile())));
    }

    private void lockCard(long card) {
        found(db.queryForObject("SELECT id FROM patient WHERE id=? FOR UPDATE", Long.class, card));
    }

    private Binding verifyOwner(Access.Session s, String password, String previous, boolean confirmed) {
        var a = s.actor();
        access.limit("secret:" + a.account(), 6);
        check(confirmed, "请确认正在管理本人的模拟手机号");
        lockCard(a.ownerId());
        sessions.lockActive(s);
        if (!a.equals(directory.authenticate(a.account(), required(password, 72, "本人就诊卡密码"))))
            throw new Fault(403, "本人就诊卡密码不正确");
        Binding actual = current(a.ownerId());
        check((actual == null ? "" : actual.ref()).equals(previous), "绑定信息已变化，请刷新后再操作");
        return actual;
    }

    @PostMapping("/bind")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Status> bind(@RequestBody BindInput input) {
        var s = owner();
        String number = mobile(input.mobile());
        Binding prior = verifyOwner(s, input.password(), input.binding(), input.confirmed());
        String key = digest(salt + number);
        sms.consume("bind:" + s.id(), key, input.challenge(), input.code());
        String masked = number.substring(0, 3) + "****" + number.substring(7);
        String ref = access.nonce(12), secret = access.nonce(32);
        long card = s.actor().ownerId();
        try {
            if (prior != null)
                db.update("DELETE FROM demo_phone WHERE card_id=?", card);
            db.update("""
                    INSERT INTO demo_phone(card_id,phone_key,masked_phone,binding_ref,handset_key)
                    VALUES(?,?,?,?,?)
                    """, card, key, masked, ref, digest(secret));
        } catch (DuplicateKeyException conflict) {
            throw new Fault(409, "此号码不可绑定，请核对或更换模拟号码");
        }
        sessions.endOtherLogins(s);
        directory.log(s.actor().signature(), prior == null ? "绑定模拟手机号" : "重新绑定模拟手机号");
        if (prior != null)
            handsetCookie(prior.ref(), "");
        handsetCookie(ref, secret);
        return new RestBean<>(new Status(masked, ref, true));
    }

    @PostMapping("/unbind")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Status> unbind(@RequestBody UnbindInput input) {
        var s = owner();
        Binding b = verifyOwner(s, input.password(), input.binding(), input.confirmed());
        check(b != null, "当前就诊卡未绑定手机号");
        db.update("DELETE FROM demo_phone WHERE card_id=?", b.card());
        sessions.endOtherLogins(s);
        directory.log(s.actor().signature(), "解绑模拟手机号");
        handsetCookie(b.ref(), "");
        return new RestBean<>(new Status("", "", false));
    }

    private Binding handset(String key) {
        var b = db.query("SELECT * FROM demo_phone WHERE phone_key=?", BINDING, key)
                .stream().findFirst().orElse(null);
        if (b == null || !trusted(b))
            throw new Fault(403, "此浏览器无法接收该号码的模拟短信，请用就诊卡登录后在「我的」中绑定");
        return b;
    }

    @PostMapping("/login-code")
    public RestBean<DemoSms.Message> loginCode(@RequestBody NumberInput input) {
        localOnly();
        access.limit("sms-send:" + request.getRemoteAddr(), 18);
        String key = digest(salt + mobile(input.mobile()));
        return send("login:" + handset(key).ref(), key);
    }

    @PostMapping("/login")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Access.Signed> login(@RequestBody LoginInput input) {
        localOnly();
        access.limit("sms-login:" + request.getRemoteAddr(), 30);
        String key = digest(salt + mobile(input.mobile()));
        var b = handset(key);
        access.limit("sms-verify:" + key, 12);
        lockCard(b.card());
        // Reissuing credentials, unbinding and logging in all serialize on the same patient row.
        check(b.equals(handset(key)), "绑定信息已变化，请重新获取模拟验证码");
        sms.consume("login:" + b.ref(), key, input.challenge(), input.code());
        var actor = directory.phoneOwner(b.card());
        directory.log(actor.signature(), "模拟手机号验证通过");
        return new RestBean<>(access.grant(actor, request));
    }
}

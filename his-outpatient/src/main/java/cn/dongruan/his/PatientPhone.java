package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.LoginSessions.digest;
import jakarta.servlet.http.*;
import java.time.Duration;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/** The teaching browser stands in for the handset. A number alone cannot receive a reset code. */
@Service
final class PatientPhone {
    private static final Set<String> LOCAL = Set.of("127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1", "localhost");
    private final Access access;
    private final PatientIdentity identity;
    private final JdbcTemplate db;
    private final DemoSms sms;
    private final HttpServletRequest request;
    private final HttpServletResponse response;

    PatientPhone(Access access, PatientIdentity identity, JdbcTemplate db, DemoSms sms,
            HttpServletRequest request, HttpServletResponse response) {
        this.access = access;
        this.identity = identity;
        this.db = db;
        this.sms = sms;
        this.request = request;
        this.response = response;
    }

    record Binding(long card, String masked, String ref, String handset, int revision) {}
    private static final RowMapper<Binding> BINDING = (rs, n) -> new Binding(rs.getLong("card_id"),
            rs.getString("masked_phone"), rs.getString("binding_ref"), rs.getString("handset_key"),
            rs.getInt("revision"));
    private static final String LOOKUP = """
            SELECT p.*, COALESCE(c.revision,0) AS revision FROM demo_phone p
            LEFT JOIN card_security c ON c.card_id=p.card_id
            """;

    private boolean https() {
        return request.isSecure() || (LOCAL.contains(request.getRemoteAddr())
                && "https".equals(request.getHeader("X-Forwarded-Proto")));
    }

    boolean available() {
        if (!identity.ready()) return false;
        if (access.demo) return LOCAL.contains(request.getRemoteAddr()) && LOCAL.contains(request.getServerName());
        return access.sample && https();
    }

    void requirePortal() {
        if (!available() || !"patient".equals(request.getHeader("X-Portal"))
                || "cross-site".equals(request.getHeader("Sec-Fetch-Site")))
            throw new Fault(403, "请在教学环境的患者入口使用模拟手机号");
    }

    Binding current(long card) {
        return db.query(LOOKUP + "WHERE p.card_id=?", BINDING, card).stream().findFirst().orElse(null);
    }

    boolean trusted(Binding b) {
        if (request.getCookies() != null)
            for (Cookie cookie : request.getCookies())
                if (("dr_phone_" + b.ref()).equals(cookie.getName())
                        && b.handset().equals(digest(cookie.getValue()))) return true;
        return false;
    }

    Binding handset(String key) {
        Binding b = db.query(LOOKUP + "WHERE p.phone_key=?", BINDING, key).stream().findFirst().orElse(null);
        if (b == null || !trusted(b))
            throw new Fault(403, "请核对手机号并使用绑定时的浏览器。如无法接收模拟验证码，请到服务窗口核验。");
        return b;
    }

    private void cookie(String ref, String secret) {
        response.addHeader("Set-Cookie", ResponseCookie.from("dr_phone_" + ref, secret)
                .httpOnly(true).sameSite("Strict").secure(https()).path("/api/account/phone")
                .maxAge(secret.isEmpty() ? Duration.ZERO : Duration.ofDays(90)).build().toString());
    }

    void remove(Binding b) {
        db.update("DELETE FROM demo_phone WHERE card_id=?", b.card());
        cookie(b.ref(), "");
    }

    // Registering a card and binding a number succeed or roll back together.
    String enroll(long card, String number, String challenge, String code) {
        if ((number == null || number.isEmpty()) && challenge == null && code == null) return "";
        requirePortal();
        String key = identity.mobileKey(number);
        sms.consume("register:" + key, key, challenge, code);
        return store(card, number, key, null).masked();
    }

    Binding store(long card, String number, String key, Binding prior) {
        String masked = number.substring(0, 3) + "****" + number.substring(7);
        String ref = access.nonce(12), secret = access.nonce(32);
        try {
            if (prior != null) db.update("DELETE FROM demo_phone WHERE card_id=?", card);
            db.update("""
                    INSERT INTO demo_phone(card_id,phone_key,masked_phone,binding_ref,handset_key)
                    VALUES(?,?,?,?,?)
                    """, card, key, masked, ref, digest(secret));
        } catch (DuplicateKeyException conflict) {
            throw new Fault(409, "此号码不可绑定，请核对或更换模拟号码");
        }
        if (prior != null) cookie(prior.ref(), "");
        cookie(ref, secret);
        return current(card);
    }
}

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

/** Teaching-only phone lookup. Reset challenges follow the active binding and card revision across devices. */
@Service
final class PatientPhone {
    private static final Set<String> LOCAL = Set.of("127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1", "localhost");
    private final Access access;
    private final PatientIdentity identity;
    private final JdbcTemplate db;
    private final DemoSms sms;
    private final HttpServletRequest request;

    PatientPhone(Access access, PatientIdentity identity, JdbcTemplate db, DemoSms sms,
            HttpServletRequest request) {
        this.access = access;
        this.identity = identity;
        this.db = db;
        this.sms = sms;
        this.request = request;
    }

    record Binding(long card, String masked, String ref, int revision) {}
    private static final RowMapper<Binding> BINDING = (rs, n) -> new Binding(rs.getLong("card_id"),
            rs.getString("masked_phone"), rs.getString("binding_ref"), rs.getInt("revision"));
    private static final String LOOKUP = """
            SELECT p.card_id, p.masked_phone, p.binding_ref, COALESCE(c.revision,0) AS revision
            FROM demo_phone p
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

    Binding forReset(String key) {
        return db.query(LOOKUP + "WHERE p.phone_key=?", BINDING, key).stream().findFirst()
                .orElseThrow(() -> new Fault(403, "请核对已绑定的模拟手机号。未绑定或已解绑，请到服务窗口核验。"));
    }

    void remove(Binding b) {
        db.update("DELETE FROM demo_phone WHERE card_id=?", b.card());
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
        String ref = access.nonce(12);
        try {
            if (prior != null) db.update("DELETE FROM demo_phone WHERE card_id=?", card);
            // Existing MySQL installations require this retired, non-null column to remain present.
            db.update("""
                    INSERT INTO demo_phone(card_id,phone_key,masked_phone,binding_ref,handset_key)
                    VALUES(?,?,?,?,'')
                    """, card, key, masked, ref);
        } catch (DuplicateKeyException conflict) {
            throw new Fault(409, "此号码不可绑定，请核对或更换模拟号码");
        }
        return current(card);
    }
}

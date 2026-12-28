package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.PATIENT;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Never persist cookie values or bearer tokens. Resolve the current grant and role on every request. */
@Repository
class LoginSessions {
    private final JdbcTemplate db;

    LoginSessions(JdbcTemplate db) {
        this.db = db;
    }

    static String digest(String raw) {
        try {
            byte[] key = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(key);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void save(String raw, String portal, Actor actor, long lifetime) {
        long now = Instant.now().getEpochSecond();
        if (db.queryForObject("SELECT COUNT(*) FROM login_session WHERE expires_second>?", Integer.class, now)
                >= 5000)
            throw new Fault(429, "当前登录人数较多，请稍后再试");
        db.update("""
                INSERT INTO login_session(session_key,portal,account_no,owner_id,card_id,auth_revision,expires_second)
                VALUES(?,?,?,?,?,?,?)
                """, digest(raw), portal, actor.account(), actor.ownerId(), actor.patientId(),
                actor.revision(), now + lifetime);
    }

    Access.Session read(String raw, String portal) {
        if (raw.isEmpty() || !java.util.Set.of("", "patient", "workbench", "admin").contains(portal))
            return null;
        return load(digest(raw), portal);
    }

    boolean active(Access.Session session) {
        return session != null && session.until().isAfter(Instant.now())
                && session.equals(load(session.id(), session.portal()));
    }

    void lockActive(Access.Session session) {
        var rows = db.queryForList("SELECT session_key FROM login_session WHERE session_key=? FOR UPDATE",
                String.class, session.id());
        if (rows.isEmpty() || !active(session))
            throw new Fault(401, "登录已结束，请重新登录");
    }

    void endOtherLogins(Access.Session keep) {
        db.update("DELETE FROM login_session WHERE owner_id=? AND session_key<>?",
                keep.actor().ownerId(), keep.id());
    }

    Access.Session load(String id, String portal) {
        return db.query("""
            SELECT s.account_no, s.owner_id, s.card_id, s.auth_revision, s.expires_second,
                   a.role_code, a.display_name, a.doctor_id, a.unit_name, p.real_name
            FROM login_session s
            LEFT JOIN staff_account a ON s.owner_id IS NULL AND a.staff_no=s.account_no
            LEFT JOIN patient p ON p.id=s.card_id
            LEFT JOIN card_security c ON c.card_id=s.owner_id
            WHERE s.session_key=? AND s.portal=? AND s.expires_second>?
              AND ((s.owner_id IS NULL AND a.enabled=1 AND a.revision=s.auth_revision)
                OR (s.owner_id IS NOT NULL AND p.id IS NOT NULL AND COALESCE(c.revision,0)=s.auth_revision
                  AND (s.owner_id=s.card_id OR EXISTS (
                    SELECT 1 FROM family_grant g WHERE g.owner_id=s.owner_id AND g.member_id=s.card_id
                  ))))
            """, rs -> {
            if (!rs.next())
                return null;
            Long owner = rs.getObject("owner_id", Long.class);
            String no = rs.getString("account_no");
            int rev = rs.getInt("auth_revision");
            Actor actor = owner == null
                    ? new Actor(Role.valueOf(rs.getString("role_code")), rs.getString("display_name"), null,
                              no, rs.getObject("doctor_id", Integer.class), rs.getString("unit_name"), null,
                              rev)
                    : new Actor(PATIENT, rs.getString("real_name"), rs.getLong("card_id"), no, null,
                              "患者服务", owner, rev);
            return new Access.Session(actor, Instant.ofEpochSecond(rs.getLong("expires_second")), id, portal);
        }, id, portal, Instant.now().getEpochSecond());
    }

    void remove(String id) {
        db.update("DELETE FROM login_session WHERE session_key=?", id);
    }

    void revokeDelegation(long owner, long member) {
        db.update("""
            DELETE FROM login_session
            WHERE owner_id<>card_id AND (?=0 OR owner_id=?) AND (?=0 OR card_id=?)
            """, owner, owner, member, member);
    }

    void expire(Instant now) {
        db.update("DELETE FROM login_session WHERE expires_second<=?", now.getEpochSecond());
    }
}

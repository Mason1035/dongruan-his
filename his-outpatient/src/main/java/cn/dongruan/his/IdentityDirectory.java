package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import static cn.dongruan.his.RegistrationService.PASSWORDS;
import cn.dongruan.his.common.PatientMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class IdentityDirectory {
    private final JdbcTemplate db;
    private final PatientMapper patients;
    private final Environment env;
    static final Map<Role, String> UNITS = Map.of(ADMIN, "信息中心", MANAGER, "运营中心", REG, "挂号收费处", NURSE, "门诊分诊台", CHECK,
            "检查科", LAB, "检验科", TREAT, "处置科", PHARMACY, "门诊药房");

    IdentityDirectory(JdbcTemplate db, PatientMapper patients, Environment env) {
        this.db = db;
        this.patients = patients;
        this.env = env;
    }

    void log(String actor, String action) {
        db.update("INSERT INTO identity_event(actor,action_name,happened_at) VALUES(?,?,?)", actor, action,
                LocalDateTime.now());
    }

    static String password(String raw) {
        return PASSWORDS.encode(validatePassword(raw));
    }

    static String validatePassword(String raw) {
        String password = required(raw, 72, "密码");
        check(password.length() >= 10 && password.getBytes(StandardCharsets.UTF_8).length <= 72
                        && !password.matches("[0-9]+") && password.matches(".*[0-9].*"),
                "密码至少 10 位，需包含数字和其他字符，最长 72 字节");
        return password;
    }

    // Servers only seed credentials explicitly provisioned at first installation.
    void initialize(boolean local, boolean sample) {
        if (db.queryForObject("SELECT count(*) FROM staff_account", Integer.class) != 0)
            return;
        add("ROOT", "林知远", ADMIN, null, local);
        add("M001", "林澄", MANAGER, null, local);
        add("R001", "许晴", REG, null, local);
        add("N001", "苏悦", NURSE, null, local);
        add("C001", "吴帆", CHECK, null, local);
        add("C002", "叶蓁", CHECK, null, local);
        add("L001", "苏洋", LAB, null, local);
        add("T001", "张宁", TREAT, null, local);
        add("P001", "姜玥", PHARMACY, null, local);
        for (int i = 0; i < Bootstrap.DOCTORS.length; i++)
            add("D00" + (i + 1), Bootstrap.DOCTORS[i], DOCTOR, i + 1, local);
        if (local && sample) {
            for (int id = 1; id <= 2; id++)
                db.update("UPDATE patient SET pin_digest=? WHERE id=?", PASSWORDS.encode("Sample-2026-" + id), id);
        }
    }

    private void add(String no, String name, Role role, Integer doctor, boolean local) {
        String key = role == ADMIN ? "HIS_ADMIN_PASSWORD" : "HIS_" + no + "_PASSWORD";
        String secret = local ? "Demo-2026-" + no : env.getProperty(key, "");
        if (!local && secret.isBlank() && role != ADMIN)
            return;
        check(local
                        || (secret.length() >= 14 && secret.getBytes(StandardCharsets.UTF_8).length <= 72
                                && secret.equals(secret.strip())),
                key + " 应为至少 14 位，最长 72 字节");
        String unit = doctor == null ? UNITS.get(role) : Bootstrap.DEPARTMENTS[Bootstrap.DEPT[doctor - 1] - 1];
        db.update("INSERT INTO staff_account(staff_no, display_name, role_code, unit_name, doctor_id, "
                  + "secret_hash, enabled) VALUES(?,?,?,?,?,?,1)",
                no, name, role.name(), unit, doctor, PASSWORDS.encode(secret));
    }

    // Unknown numbers must still incur the same password check as an incorrect patient password.
    private static final String NO_PATIENT = PASSWORDS.encode(UUID.randomUUID().toString());

    Actor authenticate(String account, String secret) {
        if (secret.getBytes(StandardCharsets.UTF_8).length > 72)
            return null;
        if (account == null) {
            PASSWORDS.matches(secret, NO_PATIENT);
            return null;
        }
        if (account.matches("[1-9][0-9]{0,15}")) {
            long card = Long.parseLong(account);
            int revision = version(card);
            Patient p = patients.patient(card);
            if (PASSWORDS.matches(secret, p == null ? NO_PATIENT : p.pinDigest) && p != null)
                return patient(card, p, revision);
            return null;
        }
        return db.query("SELECT * FROM staff_account WHERE staff_no=? AND enabled=1", rs -> {
            if (!rs.next() || !PASSWORDS.matches(secret, rs.getString("secret_hash")))
                return null;
            Role role = Role.valueOf(rs.getString("role_code"));
            return new Actor(role, rs.getString("display_name"), null, rs.getString("staff_no"),
                    rs.getObject("doctor_id", Integer.class), rs.getString("unit_name"), null,
                    rs.getInt("revision"));
        }, account);
    }

    int version(long card) {
        return db.queryForObject(
                "SELECT COALESCE(MAX(revision),0) FROM card_security WHERE card_id=?", Integer.class, card);
    }

    Actor patient(long owner, Patient p, int revision) {
        return new Actor(PATIENT, p.realName, p.id, String.valueOf(owner), null, "患者服务", owner, revision);
    }

    boolean valid(Actor a) {
        if (a.role() != PATIENT)
            return db.queryForObject(
                           "SELECT COUNT(*) FROM staff_account WHERE staff_no=? AND enabled=1 AND revision=?",
                           Integer.class, a.account(), a.revision())
                    == 1;
        return a.revision() == version(a.ownerId())
                && (a.ownerId().equals(a.patientId())
                        || db.queryForObject("SELECT COUNT(*) FROM family_grant WHERE owner_id=? AND member_id=?",
                                   Integer.class, a.ownerId(), a.patientId())
                                == 1);
    }
}

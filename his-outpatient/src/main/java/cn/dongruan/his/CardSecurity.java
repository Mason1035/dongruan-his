package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.RegistrationService.PASSWORDS;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Call in the caller's transaction. All password and phone binding changes lock the card in the same order. */
@Service
final class CardSecurity {
    private final JdbcTemplate db;
    private final Access access;

    CardSecurity(JdbcTemplate db, Access access) {
        this.db = db;
        this.access = access;
    }

    void initialize(long card) {
        // Kept empty for databases with the original NOT NULL column.
        db.update("INSERT INTO card_security(card_id,recovery_hash) VALUES(?,'')", card);
    }

    void lock(long card) {
        db.queryForList("SELECT revision FROM card_security WHERE card_id=? FOR UPDATE",
                Integer.class, card);
        check(!db.queryForList("SELECT id FROM patient WHERE id=? FOR UPDATE", Long.class, card).isEmpty(),
                "未找到就诊卡，请核对卡号");
    }

    void reset(long card, String password) {
        String digest = IdentityDirectory.password(password);
        String original = db.queryForObject("SELECT pin_digest FROM patient WHERE id=?", String.class, card);
        check(!PASSWORDS.matches(password.strip(), original), "新密码不能与原密码相同");
        check(db.update("UPDATE patient SET pin_digest=? WHERE id=?", digest, card) == 1, "就诊卡已变更");
        rotate(card);
    }

    void rotate(long card) {
        if (db.update("UPDATE card_security SET revision=revision+1 WHERE card_id=?", card) == 0)
            initialize(card);
        db.update("DELETE FROM family_grant WHERE member_id=? OR owner_id=?", card, card);
        access.revokeDelegation(0, card);
        access.revokeDelegation(card, 0);
    }
}

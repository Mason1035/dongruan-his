package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** GB 11643 format and consistency checks only. No external identity lookup or plaintext storage. */
@Service
final class PatientIdentity {
    private static final Pattern FORMAT = Pattern.compile("[0-9]{17}[0-9X]");
    private static final Pattern MOBILE = Pattern.compile("1[3-9][0-9]{9}");
    private static final Pattern ADDRESS = Pattern.compile("(1[1-5]|2[1-3]|3[1-7]|4[1-6]|5[0-4]|6[1-5]|71|8[12])[0-9]{4}");
    private static final int[] WEIGHTS = {7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2};
    private static final String CHECK = "10X98765432";
    private static final String DUPLICATE = "该证件已建卡，请使用原卡登录或到窗口核对";
    private final JdbcTemplate db;
    private final SecretKeySpec key;

    PatientIdentity(JdbcTemplate db, @Value("${his.identity-key:}") String secret,
                    @Value("${spring.datasource.url}") String url) {
        this.db = db;
        byte[] bytes = new byte[32];
        if (secret.matches("[a-fA-F0-9]{64}")) bytes = HexFormat.of().parseHex(secret);
        else if (secret.isBlank() && url.startsWith("jdbc:h2:mem:")) new SecureRandom().nextBytes(bytes);
        else {
            // Existing cards continue working. Never generate an ephemeral key for persistent databases.
            key = null;
            return;
        }
        key = new SecretKeySpec(bytes, "HmacSHA256");
        Arrays.fill(bytes, (byte) 0);
    }

    static String cardName(String name) {
        String checked = required(name, 30, "姓名");
        if (java.text.Normalizer.normalize(checked, java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\s\\p{P}\\p{Cf}]+", "").matches(".*[0-9]{17}[0-9xX].*"))
            throw new Fault(400, "请勿在姓名中填写身份证号码");
        return checked;
    }

    static String validate(String value, Integer age, String gender, LocalDate today) {
        String number = required(value, 18, "身份证号码").toUpperCase(Locale.ROOT);
        if (!FORMAT.matcher(number).matches()) throw new Fault(400, "请输入18位居民身份证号码，末位可以是X");
        if (!ADDRESS.matcher(number.substring(0,6)).matches() || number.startsWith("00",4))
            throw new Fault(400, "身份证地址码有误，请核对前六位");
        LocalDate born;
        try {
            born = LocalDate.parse(number.substring(6,14), DateTimeFormatter.BASIC_ISO_DATE);
        } catch (DateTimeException e) {
            throw new Fault(400, "身份证中的出生日期无效");
        }
        int years = Period.between(born, today).getYears();
        if (born.isAfter(today) || years > 120) throw new Fault(400, "请核对身份证中的出生日期和年龄");
        if (number.startsWith("000",14)) throw new Fault(400, "身份证顺序码无效");
        if (checkDigit(number) != number.charAt(17)) throw new Fault(400, "身份证校验位不正确，请核对号码");
        check(age != null && age == years && ((number.charAt(16)-'0') % 2 == 0 ? "女" : "男").equals(gender),
                "年龄或性别与身份证不符，请核对");
        return number;
    }

    private static char checkDigit(String number) {
        int sum = 0;
        for (int i=0; i<17; i++) sum += (number.charAt(i)-'0') * WEIGHTS[i];
        return CHECK.charAt(sum % 11);
    }

    // A fictional address segment for generated classroom examples. No caller-supplied identity.
    static final String SAMPLE_PREFIX = "119999";
    private static final SecureRandom SAMPLES = new SecureRandom();
    record Sample(String name, String idNumber, int age, String gender) {
        @Override public String toString() { return "Sample[redacted]"; }
    }

    Sample newSample() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        for (int i = 0; i < 5; i++) {
            LocalDate born = today.minusYears(18).minusDays(SAMPLES.nextInt(42 * 365));
            int serial = SAMPLES.nextInt(999) + 1;
            String prefix = SAMPLE_PREFIX + born.format(DateTimeFormatter.BASIC_ISO_DATE)
                    + String.format(Locale.ROOT, "%03d", serial);
            String number = prefix + checkDigit(prefix);
            if (db.queryForObject("SELECT COUNT(*) FROM patient_identity WHERE identity_digest=?",
                    Integer.class, keyedDigest(number)) == 0)
                return new Sample("模拟访客" + prefix.substring(14), number,
                        Period.between(born, today).getYears(), serial % 2 == 0 ? "女" : "男");
        }
        throw new Fault(503, "暂时无法生成模拟资料，请重试");
    }

    String fingerprint(String number, Integer age, String gender) {
        String checked = validate(number, age, gender, LocalDate.now(ZoneId.of("Asia/Shanghai")));
        return keyedDigest(checked);
    }

    boolean ready() {
        return key != null;
    }

    String mobileKey(String mobile) {
        if (mobile == null || !MOBILE.matcher(mobile).matches())
            throw new Fault(400, "请输入 11 位中国大陆手机号，以 13 至 19 开头");
        // A different input namespace from identity numbers. Persistent across restarts.
        return keyedDigest("phone-reset:v1:" + mobile);
    }

    // Only an existing, validated enrollment can match. Never infer a card from age, name or a masked number.
    String loginAccount(String input, boolean privateChannel, boolean phoneEnabled) {
        if (FORMAT.matcher(input).matches()) {
            if (!privateChannel || !ready()) return null;
            return db.query("SELECT card_id FROM patient_identity WHERE identity_digest=?",
                    rs -> rs.next() ? Long.toString(rs.getLong(1)) : null, keyedDigest(input));
        }
        if (!MOBILE.matcher(input).matches() || !privateChannel || !phoneEnabled || !ready()) return input;

        // Hold the binding until the session is saved. An unbind/rebind must also revoke a concurrent login.
        Long owner = db.query("SELECT card_id FROM demo_phone WHERE phone_key=? FOR UPDATE",
                rs -> rs.next() ? rs.getLong(1) : null, mobileKey(input));
        if (owner == null) return input; // Old card numbers can themselves be 11 digits.
        long numeric = Long.parseLong(input);
        if (numeric != owner && db.queryForObject("SELECT COUNT(*) FROM patient WHERE id=?", Integer.class, numeric) != 0)
            return null; // Never choose between two patients on the basis of their passwords.
        return Long.toString(owner);
    }

    private String keyedDigest(String checked) {
        if (key == null) throw new Fault(503, "建卡身份保护未就绪，请联系管理员");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(checked.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException unavailable) {
            throw new Fault(503, "暂时无法完成建卡校验，请稍后重试");
        }
    }

    void available(String digest) {
        check(digest != null, "请先核对身份证号码");
        check(db.queryForObject("SELECT COUNT(*) FROM patient_identity WHERE identity_digest=?",
                Integer.class, digest) == 0, DUPLICATE);
    }

    void bind(long cardId, String digest) {
        try {
            db.update("INSERT INTO patient_identity(card_id,identity_digest) VALUES(?,?)", cardId, digest);
        } catch (DuplicateKeyException conflict) {
            throw new Fault(409, DUPLICATE);
        }
    }
}

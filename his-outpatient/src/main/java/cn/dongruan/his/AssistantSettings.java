package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Only the redacted View crosses the HTTP boundary. Never log keys or ciphertext. */
@Service
class AssistantSettings {
    static final List<String> MODELS = List.of("deepseek-flash", "deepseek-v4-pro");
    record View(boolean enabled, String model, int topK, int revision, boolean hasKey, String keySource,
                boolean canStoreKey, boolean hasServerKey, boolean transientStore, boolean keyError,
                LocalDateTime updatedAt, List<String> models) {}
    record Change(Boolean enabled, String model, Integer topK, Integer revision, String keyAction,
                  @JsonProperty(access=JsonProperty.Access.WRITE_ONLY) String apiKey) {
        @Override public String toString() { return "AssistantSettings.Change[redacted]"; }
    }
    record Runtime(boolean enabled, String model, int topK, int revision, String apiKey) {
        @Override public String toString() { return "AssistantSettings.Runtime[redacted]"; }
    }
    private record Saved(boolean enabled, String model, int topK, String source, String cipher,
                         int revision, LocalDateTime updated) {
        @Override public String toString() { return "AssistantSettings.Saved[redacted]"; }
    }
    private final JdbcTemplate db;
    private final IdentityDirectory directory;
    private final String serverKey, defaultModel;
    private final boolean transientStore;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec protector;

    AssistantSettings(JdbcTemplate db, IdentityDirectory directory,
                       @Value("${his.api-key:}") String serverKey, @Value("${his.model:deepseek-flash}") String model,
                       @Value("${his.rag-master-key:}") String master, @Value("${spring.datasource.url}") String url) {
        this.db = db;
        this.directory = directory;
        this.serverKey = serverKey.strip();
        this.defaultModel = MODELS.contains(model) ? model : MODELS.get(0);
        transientStore = url.startsWith("jdbc:h2:mem:");
        if (master.matches("[a-fA-F0-9]{64}")) {
            protector = new SecretKeySpec(HexFormat.of().parseHex(master), "AES");
        } else if (transientStore && master.isBlank()) {
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            protector = new SecretKeySpec(bytes, "AES");
            Arrays.fill(bytes, (byte) 0);
        } else {
            protector = null;
        }
    }

    private Saved saved() {
        return db.queryForObject("SELECT * FROM assistant_profile WHERE id=1", (rs, i) -> {
            int revision = rs.getInt("revision");
            return new Saved(rs.getBoolean("enabled"), revision == 0 ? defaultModel : rs.getString("model_id"),
                    rs.getInt("top_k"), rs.getString("key_source"), rs.getString("key_cipher"), revision,
                    rs.getObject("updated_at", LocalDateTime.class));
        });
    }

    private Cipher aes(int mode, byte[] iv) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, protector, new GCMParameterSpec(128, iv));
        cipher.updateAAD("drhis:assistant_profile:1:deepseek:v1".getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }

    private String seal(String key) {
        if (protector == null)
            throw new Fault(409, "请先在服务器设置 HIS_RAG_MASTER_KEY，再保存接口密钥");
        if (!key.matches("sk-[a-zA-Z0-9_-]{16,200}"))
            throw new Fault(400, "请填写完整的 DeepSeek API Key");
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            byte[] encrypted = aes(Cipher.ENCRYPT_MODE, iv).doFinal(key.getBytes(StandardCharsets.UTF_8));
            byte[] packed = Arrays.copyOf(iv, iv.length + encrypted.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(packed);
        } catch (GeneralSecurityException e) {
            throw new Fault(503, "密钥保护暂不可用，原设置未变更");
        }
    }

    private String resolve(Saved s) {
        if ("SERVER".equals(s.source)) return serverKey;
        if (!"STORED".equals(s.source) || protector == null || s.cipher == null) return "";
        try {
            byte[] packed = Base64.getDecoder().decode(s.cipher);
            if (packed.length < 29) return "";
            byte[] decoded = aes(Cipher.DECRYPT_MODE, Arrays.copyOf(packed, 12))
                                     .doFinal(packed, 12, packed.length - 12);
            try { return new String(decoded, StandardCharsets.UTF_8); }
            finally { Arrays.fill(decoded, (byte) 0); }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return "";
        }
    }

    private View view(Saved s) {
        boolean ok = !resolve(s).isBlank();
        return new View(s.enabled && ok, s.model, s.topK, s.revision, ok,
                "SERVER".equals(s.source) && !ok ? "NONE" : s.source,
                protector != null, !serverKey.isBlank(), transientStore,
                ("STORED".equals(s.source) || s.enabled) && !ok, s.updated, MODELS);
    }

    View view() { return view(saved()); }
    int topK() { return saved().topK; }
    Runtime current() {
        Saved s = saved();
        String key = s.enabled ? resolve(s) : "";
        return new Runtime(!key.isBlank(), s.model, s.topK, s.revision, key);
    }

    Runtime forProbe(Integer revision) {
        Saved s = saved();
        check(Objects.equals(revision, s.revision), "配置已更新，请刷新再检测");
        String key = resolve(s);
        check(!key.isBlank(), "尚未配置可用密钥，请先保存");
        return new Runtime(s.enabled, s.model, s.topK, s.revision, key);
    }

    @Transactional
    public View save(Change form, Actor actor) {
        Saved old = saved();
        check(Objects.equals(form.revision, old.revision), "配置已更新，请刷新后再保存");
        if (form.model == null || !MODELS.contains(form.model) || form.topK == null || form.topK < 1
                || form.topK > 5 || form.enabled == null)
            throw new Fault(400, "请选择支持的模型，检索条数应为 1 至 5");
        String source = old.source, cipher = old.cipher;
        String action = required(form.keyAction, 12, "密钥操作");
        if (!"REPLACE".equals(action) && form.apiKey != null && !form.apiKey.isBlank())
            throw new Fault(400, "请先选择更换密钥");
        switch (action) {
            case "KEEP" -> {}
            case "REPLACE" -> {
                cipher = seal(required(form.apiKey, 203, "接口密钥"));
                source = "STORED";
            }
            case "CLEAR" -> { source = "NONE"; cipher = null; }
            case "SERVER" -> {
                check(!serverKey.isBlank(), "服务器没有预置接口密钥");
                source = "SERVER";
                cipher = null;
            }
            default -> throw new Fault(400, "密钥操作无效");
        }
        boolean enabled = form.enabled && !"CLEAR".equals(action);
        Saved next = new Saved(enabled, form.model, form.topK, source, cipher, old.revision + 1, LocalDateTime.now());
        check(!enabled || !resolve(next).isBlank(), "启用 DeepSeek 前请先配置可用密钥");
        check(db.update("""
                UPDATE assistant_profile SET enabled=?, model_id=?, top_k=?, key_source=?, key_cipher=?,
                       revision=revision+1, updated_at=? WHERE id=1 AND revision=?
                """, enabled ? 1 : 0, form.model, form.topK, source, cipher, next.updated, old.revision) == 1,
                "配置已更新，请刷新后再保存");
        directory.log(actor.signature(), "云医助手设置 v" + next.revision + " · " +
                (enabled ? "开启" : "关闭") + " · " + form.model + " · K=" + form.topK + " · " + action);
        return view(next);
    }
}

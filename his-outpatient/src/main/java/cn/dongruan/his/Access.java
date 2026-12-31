package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.time.*;
import java.security.SecureRandom;
import jakarta.servlet.http.*;
import org.springframework.http.ResponseCookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.*;

@Component
@EnableScheduling
public class Access {
    @Autowired IdentityDirectory identities;
    @Autowired PatientIdentity patientIdentity;
    @Autowired HttpServletResponse response;
    public record Signed(String token, Actor actor) {}

    // A checkout belongs to a login session, not to every person sharing a teaching role.
    record Session(Actor actor, Instant until, String id, String portal) {}

    @Autowired LoginSessions sessions;
    private static final int LOGIN_SECONDS = 90 * 60;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public final boolean demo;
    public final boolean sample;

    public Access(Environment env, @Value("${his.demo}") boolean demo, @Value("${his.sample}") boolean sample,
            @Value("${his.admin-key}") String adminKey) {
        this.sample = sample;
        // A proxy or a mistaken profile must not turn a production schema into a public demo.
        this.demo = demo && env.matchesProfiles("local") && !env.matchesProfiles("mysql")
                && env.getProperty("spring.datasource.url", "").startsWith("jdbc:h2:mem:")
                && "127.0.0.1".equals(env.getProperty("server.address"));
        if (demo && !this.demo)
            throw new IllegalArgumentException("预置演示密码只允许本机内存模式");
        if (!this.demo
                && (adminKey.strip().length() < 14 || !adminKey.equals(adminKey.strip())
                        || adminKey.length() > 100))
            throw new IllegalArgumentException("请为服务器设置至少 14 位的 HIS_ADMIN_PASSWORD");
    }

    public Actor current(HttpServletRequest r) {
        return session(r).actor();
    }

    boolean active(Session s) {
        return sessions.active(s);
    }

    // Web tabs retain only a selector. A per-login HttpOnly cookie carries the secret.
    // Explicit API clients without X-Portal use a separate bearer session.
    private String portal(HttpServletRequest r) {
        return Objects.toString(r.getHeader("X-Portal"), "");
    }

    private void cookie(HttpServletRequest r, String selector, String value, int age) {
        response.addHeader("Set-Cookie",
                ResponseCookie.from("dr_" + selector, value)
                        .httpOnly(true)
                        .secure(https(r))
                        .sameSite("Strict")
                        .path("/api")
                        .maxAge(age)
                        .build()
                        .toString());
    }

    private String key(HttpServletRequest r) {
        String id = Objects.toString(r.getHeader("X-Session"), "");
        if (portal(r).isEmpty())
            return id;
        if (id.matches("[A-Za-z0-9_-]{16}") && r.getCookies() != null)
            for (Cookie c : r.getCookies())
                if (c.getName().equals("dr_" + id))
                    return id + "." + c.getValue();
        return "";
    }

    Session session(HttpServletRequest r) {
        Session s = sessions.read(key(r), portal(r));
        if (s == null)
            throw new Fault(401, "请重新登录");
        return s;
    }

    Session logout(HttpServletRequest r) {
        Session s = sessions.read(key(r), portal(r));
        if (s == null)
            return null;
        sessions.remove(s.id());
        if (!s.portal().isEmpty())
            cookie(r, r.getHeader("X-Session"), "", 0);
        identities.log(s.actor().signature(), "退出登录");
        return s;
    }

    String nonce(int n) {
        byte[] key = new byte[n];
        random.nextBytes(key);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key);
    }

    synchronized Signed grant(Actor a, HttpServletRequest request) {
        String portal = portal(request);
        String target = switch (a.role()) {
            case ADMIN, MANAGER -> "admin";
            case PATIENT -> "patient";
            default -> "workbench";
        };
        if (!portal.isEmpty() && !portal.equals(target))
            throw new Fault(403, "此账号不属于当前入口");
        String secret = nonce(32);
        String selector = portal.isEmpty() ? secret : nonce(12);
        String id = portal.isEmpty() ? secret : selector + "." + secret;
        sessions.save(id,portal,a,LOGIN_SECONDS);
        if (!portal.isEmpty())
            cookie(request, selector, secret, LOGIN_SECONDS);
        identities.log(a.signature(), "登录 · " + target);
        return new Signed(selector, a);
    }

    // Removing a grant must also end its open delegated sessions, even if the two cards link again.
    void revokeDelegation(long owner, long member) {
        sessions.revokeDelegation(owner,member);
    }

    static final class RetryLater extends Fault {
        final long seconds;

        RetryLater(Instant now, Instant until) {
            this(Duration.between(now, until));
        }

        private RetryLater(Duration wait) {
            this(Math.max(1, wait.getSeconds() + (wait.getNano() == 0 ? 0 : 1)));
        }

        private RetryLater(long seconds) {
            super(429, "请求较多，请在 " + seconds + " 秒后重试");
            this.seconds = seconds;
        }
    }

    public void limit(String key, int max) {
        Deque<Instant> q = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            Instant now = Instant.now();
            while (!q.isEmpty() && !q.peek().isAfter(now.minusSeconds(60))) q.removeFirst();
            if (q.size() >= max)
                throw new RetryLater(now, q.peek().plusSeconds(60));
            q.addLast(now);
        }
    }

    @Scheduled(fixedDelay = 60000)
    void expire() {
        Instant now = Instant.now();
        sessions.expire(now);
        attempts.values().removeIf(q -> {
            synchronized (q) {
                return q.isEmpty() || q.peekLast().isBefore(now.minusSeconds(60));
            }
        });
    }

    private static final Set<String> LOCAL = Set.of("127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1", "localhost");

    // Only the loopback reverse proxy can assert TLS. It overwrites the forwarding headers.
    static boolean https(HttpServletRequest req) {
        return req.isSecure() || (LOCAL.contains(req.getRemoteAddr())
                && "https".equals(req.getHeader("X-Forwarded-Proto"))
                && Collections.list(req.getHeaders("X-Forwarded-Proto")).size() == 1);
    }

    // Only our loopback TLS proxy overwrites both headers with the same single client address.
    static String enrollmentClient(HttpServletRequest req) {
        String peer = req.getRemoteAddr();
        if (!LOCAL.contains(peer) || req.isSecure() || !https(req)) return peer;
        String address = req.getHeader("X-Real-IP");
        if (address == null || !address.matches("[0-9a-fA-F:.]{2,45}")
                || !address.equals(req.getHeader("X-Forwarded-For"))
                || Collections.list(req.getHeaders("X-Real-IP")).size() != 1
                || Collections.list(req.getHeaders("X-Forwarded-For")).size() != 1) return peer;
        return address;
    }

    static boolean directLocal(HttpServletRequest req) {
        return LOCAL.contains(req.getRemoteAddr()) && LOCAL.contains(req.getServerName())
                && req.getHeader("Forwarded") == null && req.getHeader("X-Forwarded-For") == null
                && req.getHeader("X-Forwarded-Host") == null && req.getHeader("X-Forwarded-Proto") == null
                && req.getHeader("X-Real-IP") == null;
    }

    boolean privateChannel(HttpServletRequest req) {
        return demo ? directLocal(req) : https(req);
    }

    public Signed login(Login l, HttpServletRequest req) {
        limit("login:" + req.getRemoteAddr(), 100);
        String input = required(l.account(), 24, "登录账号").toUpperCase(Locale.ROOT);
        String secret = required(l.password(), 72, "密码");
        String portal = portal(req);
        boolean allowAliases = (portal.isEmpty() || portal.equals("patient")) && privateChannel(req)
                && !"cross-site".equals(req.getHeader("Sec-Fetch-Site"));
        String account = input.equals("ADMIN") ? "ROOT" : patientIdentity.loginAccount(input, allowAliases, demo || sample);
        // All aliases use the same failure limit. No raw identifiers in attempt keys or session records.
        String bucket = "account:" + LoginSessions.digest(account == null ? input : account);
        limit(bucket, 16);
        Actor actor = identities.authenticate(account, secret);
        if (actor != null) {
            Signed signed = grant(actor, req);
            attempts.remove(bucket);
            return signed;
        }
        identities.log("未认证", "登录失败");
        throw new Fault(401, "账号或密码不正确");
    }
}

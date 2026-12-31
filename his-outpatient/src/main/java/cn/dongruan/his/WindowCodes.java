package cn.dongruan.his;

import cn.dongruan.his.PatientPhone.Binding;
import cn.dongruan.his.common.Domain.Fault;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Staff-verified operations and a separate self-service classroom exercise. */
@Component
final class WindowCodes {
    static final int LIFETIME = 300, RESEND = 30, ATTEMPTS = 5;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Pending> pending = new HashMap<>();

    record Issued(String code, int remainingSeconds) {
        @Override public String toString() { return "Issued[redacted]"; }
    }

    // One live code per operation and subject. Never retain names or raw ID / phone numbers.
    record Target(String subject, String details) {
        static Target registration(String digest, String name, String phoneKey) {
            return new Target("register:" + digest, LoginSessions.digest(name) + ":" + phoneKey);
        }

        static Target sample(String digest, String name, String phoneKey) {
            return new Target("sample-card:" + digest, LoginSessions.digest(name) + ":" + phoneKey);
        }

        static Target binding(long card, int revision, Binding prior, String phoneKey) {
            return new Target("bind:" + card, revision + ":" + (prior == null ? "" : prior.ref()) + ":" + phoneKey);
        }

        static Target reset(Binding b, String phoneKey) {
            return new Target("reset:" + b.ref() + ":" + b.revision(), phoneKey);
        }

        @Override public String toString() { return "Target[redacted]"; }
    }

    private record Pending(String details, String salt, String digest, Instant issued, int attempts) {}

    WindowCodes() { this(Clock.systemUTC()); }
    WindowCodes(Clock clock) { this.clock = clock; }

    Issued issue(Target target) {
        return issue(target, () -> {});
    }

    synchronized Issued issue(Target target, Runnable reserve) {
        Instant now = clock.instant();
        Pending prior = pending.get(target.subject());
        // A correction to the typed name or phone replaces the prior mock proof immediately.
        if (prior != null && now.isBefore(prior.issued().plusSeconds(RESEND))
                && (!target.subject().startsWith("sample-card:") || prior.details().equals(target.details())))
            throw new Access.RetryLater(now, prior.issued().plusSeconds(RESEND));
        // Count only issuances. A duplicate tap during the cooldown must not extend the wait.
        reserve.run();
        String code;
        do {
            code = String.format(Locale.ROOT, "%08d", random.nextInt(100_000_000));
        } while (prior != null && prior.digest().equals(LoginSessions.digest(prior.salt() + code)));
        String salt = UUID.randomUUID().toString();
        pending.put(target.subject(), new Pending(target.details(), salt, LoginSessions.digest(salt + code), now, 0));
        return new Issued(code, LIFETIME);
    }

    static Fault invalid() {
        return new Fault(403, "信息或窗口核验码有误，核验码失效请到窗口重新核验");
    }

    // Never distinguish an unknown account, expired/replayed code, wrong purpose or mismatch.
    synchronized void consume(Target target, String code) {
        Pending p = pending.get(target.subject());
        if (p == null || !clock.instant().isBefore(p.issued().plusSeconds(LIFETIME))) throw invalid();
        if (!p.details().equals(target.details()) || code == null || !code.matches("[0-9]{8}")
                || !MessageDigest.isEqual(p.digest().getBytes(StandardCharsets.US_ASCII),
                        LoginSessions.digest(p.salt() + code).getBytes(StandardCharsets.US_ASCII))) {
            int attempts = p.attempts() + 1;
            if (attempts >= ATTEMPTS) pending.remove(target.subject());
            else pending.put(target.subject(), new Pending(p.details(), p.salt(), p.digest(), p.issued(), attempts));
            throw invalid();
        }
        pending.remove(target.subject());
    }

    @Scheduled(fixedDelay = 60000)
    synchronized void cleanup() {
        Instant now = clock.instant();
        pending.values().removeIf(p -> !now.isBefore(p.issued().plusSeconds(LIFETIME)));
    }
}

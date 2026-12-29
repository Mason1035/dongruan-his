package cn.dongruan.his;

import cn.dongruan.his.common.Domain.Fault;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** No outbound SMS. Codes live briefly in memory, never in the audit trail or database. */
@Component
class DemoSms {
    static final int LIFETIME = 120, RESEND = 30, ATTEMPTS = 5;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Pending> pending = new HashMap<>();

    record Message(String challenge, String demoCode, int remainingSeconds, int resendSeconds) {
        @Override public String toString() { return "Message[redacted]"; }
    }
    private record Pending(String challenge, String phoneKey, String digest, Instant sent, int attempts) {}

    DemoSms() {
        this(Clock.systemUTC());
    }

    DemoSms(Clock clock) {
        this.clock = clock;
    }

    synchronized Message issue(String subject, String phoneKey) {
        Instant now = clock.instant();
        Pending prior = pending.get(subject);
        if (prior != null && now.isBefore(prior.sent().plusSeconds(RESEND)))
            throw new Fault(429, "获取过于频繁，请在上次获取 30 秒后重试");
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1000000));
        String challenge = UUID.randomUUID().toString();
        pending.put(subject, new Pending(challenge, phoneKey, LoginSessions.digest(challenge + code), now, 0));
        return new Message(challenge, code, LIFETIME, RESEND);
    }

    // Verification and consumption are one operation, even across two simultaneous HTTP requests.
    synchronized void consume(String subject, String phoneKey, String challenge, String code) {
        Pending p = pending.get(subject);
        if (p == null || !p.challenge().equals(challenge)
                || !clock.instant().isBefore(p.sent().plusSeconds(LIFETIME)))
            throw new Fault(409, "模拟验证码已失效，请重新获取");
        if (p.attempts() >= ATTEMPTS)
            throw new Fault(429, "错误次数过多，请重新获取模拟验证码");
        if (!p.phoneKey().equals(phoneKey) || code == null || !code.matches("[0-9]{6}")
                || !p.digest().equals(LoginSessions.digest(challenge + code))) {
            pending.put(subject, new Pending(challenge, p.phoneKey(), p.digest(), p.sent(), p.attempts() + 1));
            if (p.attempts() + 1 == ATTEMPTS)
                throw new Fault(429, "错误次数过多，请重新获取模拟验证码");
            throw new Fault(403, "手机号或验证码不正确");
        }
        pending.remove(subject);
    }

    @Scheduled(fixedDelay = 60000)
    synchronized void cleanup() {
        Instant now = clock.instant();
        pending.values().removeIf(p -> !now.isBefore(p.sent().plusSeconds(LIFETIME)));
    }
}

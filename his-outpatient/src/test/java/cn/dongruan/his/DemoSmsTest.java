package cn.dongruan.his;

import cn.dongruan.his.common.Domain.Fault;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class DemoSmsTest {
    private static class ManualClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    private final ManualClock clock = new ManualClock();
    private final DemoSms sms = new DemoSms(clock);

    @Test
    void resendAndTimeoutAreEnforcedAtTheBoundaryAndTheOldCodeNeverComesBack() {
        var first = sms.issue("reset", "one");
        clock.now = clock.now.plusSeconds(29);
        assertThatThrownBy(() -> sms.issue("reset", "one")).isInstanceOf(Fault.class);
        clock.now = clock.now.plusSeconds(1);
        var second = sms.issue("reset", "one");
        assertThatThrownBy(() -> sms.consume("reset", "one", first.challenge(), first.demoCode()))
                .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> sms.consume("bind", "one", second.challenge(), second.demoCode()))
                .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> sms.consume("reset", "two", second.challenge(), second.demoCode()))
                .isInstanceOf(Fault.class);
        clock.now = clock.now.plusSeconds(120);
        assertThatThrownBy(() -> sms.consume("reset", "one", second.challenge(), second.demoCode()))
                .isInstanceOf(Fault.class);
    }

    @Test
    void repeatedFailuresInvalidateTheChallengeEvenWithTheCorrectCode() {
        var message = sms.issue("bind", "one");
        for (int i = 0; i < 5; i++)
            assertThatThrownBy(() -> sms.consume("bind", "one", message.challenge(), "wrong"))
                    .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> sms.consume("bind", "one", message.challenge(), message.demoCode()))
                .isInstanceOf(Fault.class).hasMessageContaining("错误次数");
    }

    @Test
    void simultaneousSubmissionsConsumeExactlyOneCode() throws Exception {
        var message = sms.issue("reset", "one");
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<Boolean> submit = () -> {
            start.await(3, TimeUnit.SECONDS);
            try {
                sms.consume("reset", "one", message.challenge(), message.demoCode());
                return true;
            } catch (Fault alreadyUsed) {
                return false;
            }
        };
        try {
            var replies = pool.invokeAll(List.of(submit, submit));
            assertThat(List.of(replies.get(0).get(), replies.get(1).get())).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
    }
}

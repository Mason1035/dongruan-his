package cn.dongruan.his;

import cn.dongruan.his.common.Domain.Fault;
import cn.dongruan.his.WindowCodes.Target;
import static org.assertj.core.api.Assertions.*;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class WindowCodesTest {
    private static class ManualClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    private final ManualClock clock = new ManualClock();
    private final WindowCodes codes = new WindowCodes(clock);

    @Test
    void resendAndTimeoutAreEnforcedAtTheBoundaryAndTheOldCodeNeverComesBack() {
        var first = codes.issue(new Target("reset", "one"));
        clock.now = clock.now.plusMillis(29999);
        assertThatThrownBy(() -> codes.issue(new Target("reset", "one")))
                .isInstanceOfSatisfying(Access.RetryLater.class, retry -> assertThat(retry.seconds).isEqualTo(1));
        clock.now = clock.now.plusMillis(1);
        var second = codes.issue(new Target("reset", "one"));
        assertThatThrownBy(() -> codes.consume(new Target("reset", "one"), first.code()))
                .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> codes.consume(new Target("bind", "one"), second.code()))
                .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> codes.consume(new Target("reset", "two"), second.code()))
                .isInstanceOf(Fault.class);
        clock.now = clock.now.plusSeconds(WindowCodes.LIFETIME);
        assertThatThrownBy(() -> codes.consume(new Target("reset", "one"), second.code()))
                .isInstanceOf(Fault.class);
    }

    @Test
    void repeatedFailuresInvalidateTheChallengeEvenWithTheCorrectCode() {
        var message = codes.issue(new Target("bind", "one"));
        for (int i = 0; i < 5; i++)
            assertThatThrownBy(() -> codes.consume(new Target("bind", "one"), "wrong"))
                    .isInstanceOf(Fault.class);
        assertThatThrownBy(() -> codes.consume(new Target("bind", "one"), message.code()))
                .isInstanceOf(Fault.class).hasMessageContaining("核验码");
    }

    @Test
    void simultaneousSubmissionsConsumeExactlyOneCode() throws Exception {
        var message = codes.issue(new Target("reset", "one"));
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<Boolean> submit = () -> {
            start.await(3, TimeUnit.SECONDS);
            try {
                codes.consume(new Target("reset", "one"), message.code());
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

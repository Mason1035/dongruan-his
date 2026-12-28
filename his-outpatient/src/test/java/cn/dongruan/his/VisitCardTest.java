package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class VisitCardTest extends ClinicSupport {
    private static final String CARD = "/account/card/";
    @Autowired JdbcTemplate db;

    private record Person(String token, long id) {}

    private Person create() throws Exception {
        String pass = "Registration-07-" + key();
        var id = post("", "/account/register", Map.of("idNumber", testIdentity(22, "男"), "name", "测试就诊码", "age", 22, "gender", "男",
                "confirmed", true, "password", pass)).path("card").asLong();
        return new Person(post("", "/login", Map.of("account", Long.toString(id), "password", pass))
                .path("token").asText(), id);
    }

    private Map<String, String> issue(String token) throws Exception {
        var response = post(token, CARD + "issue", Map.of());
        assertThat(response.path("remainingSeconds").asInt()).isBetween(1, 90);
        assertThat(response.path("code").asText()).matches("DRC-[A-Za-z0-9_-]{32}");
        assertThat(response.toString()).doesNotContain("patientId", "cardId", "测试就诊码");
        return Map.of("code", response.path("code").asText());
    }

    private long book(String patient) throws Exception {
        return admit(patient, registration(4, today)).at("/visit/id").asLong();
    }

    private Map<String, Object> confirmation(JsonNode read, long id) {
        return Map.of("proof", read.path("proof").asText(), "visitId", id, "revision", 1, "confirmed", true);
    }

    @Test
    void oneWindowAndOneAppointmentOnlyWithTheOrdinaryQueueRules() throws Exception {
        var holder = create();
        String patient = holder.token(), cashier = role("REG"), otherCashier = role("REG");
        long id = book(patient);
        var code = issue(patient);
        for (String unauthorized : List.of(patient, role("D007"), role("ROOT"))) {
            expect(unauthorized, "POST", CARD + "read", code, 403);
        }
        expect("", "POST", CARD + "read", code, 401);
        expect(cashier, "POST", CARD + "issue", Map.of(), 403);
        var read = post(cashier, CARD + "read", code);
        assertThat(read.toString()).doesNotContain("测试就诊码", "patientId", "cardId", "gender", "pinDigest");
        assertThat(read.at("/bookings/0/id").asLong()).isEqualTo(id);
        assertThat(read.at("/bookings/0/arrivalStatus").asText()).isEqualTo("OPEN");
        assertThat(post(patient, CARD + "status", code).get("state").asText()).isEqualTo("READ");
        expect(otherCashier, "POST", CARD + "read", code, 409);
        String proof = read.get("proof").asText();
        var stored = db.queryForMap("SELECT * FROM visit_card_pass WHERE card_id=?", holder.id());
        assertThat(stored.toString()).doesNotContain(code.get("code"), proof, patient, cashier);
        expect(otherCashier, "POST", CARD + "check-in", confirmation(read, id), 409);
        expect(cashier, "POST", CARD + "check-in", confirmation(read, id + 1), 403);
        expect(cashier, "POST", CARD + "check-in",
                Map.of("proof", proof, "visitId", id, "revision", 2, "confirmed", true), 409);
        expect(cashier, "POST", CARD + "check-in",
                Map.of("proof", proof, "visitId", id, "revision", 1, "confirmed", false), 409);
        var ok = post(cashier, CARD + "check-in", confirmation(read, id));
        assertThat(ok.get("queueNo")).isEqualTo(read.at("/bookings/0/queueNo"));
        assertThat(post(patient, CARD + "status", code).get("state").asText()).isEqualTo("DONE");
        assertThat(get(patient, "/board").at("/visits/0/visitState").asText()).isEqualTo("WAITING");
        expect(cashier, "POST", CARD + "check-in", confirmation(read, id), 409);
        expect(patient, "POST", "/appointments/" + id + "/check-in", Map.of("revision", 1), 409);
        action(patient, "/visits/" + id + "/transition", "cancel");
    }

    @Test
    void refreshExpiryCancellationAndLogoutInvalidateBothStages() throws Exception {
        var holder = create();
        String patient = holder.token(), cashier = role("REG");
        long id = book(patient);
        var original = issue(patient);
        var fresh = issue(patient);
        expect(cashier, "POST", CARD + "read", original, 409);
        db.update("UPDATE visit_card_pass SET expires_second=0 WHERE card_id=?", holder.id());
        expect(cashier, "POST", CARD + "read", fresh, 409);
        var revoked = issue(patient);
        var proof = post(cashier, CARD + "read", revoked);
        post(patient, CARD + "revoke", revoked);
        expect(cashier, "POST", CARD + "check-in", confirmation(proof, id), 409);
        var timed = post(cashier, CARD + "read", issue(patient));
        db.update("UPDATE visit_card_pass SET expires_second=0 WHERE card_id=?", holder.id());
        expect(cashier, "POST", CARD + "check-in", confirmation(timed, id), 409);
        var last = post(cashier, CARD + "read", issue(patient));
        post(patient, "/logout", Map.of());
        expect(cashier, "POST", CARD + "check-in", confirmation(last, id), 409);
        assertThat(get(cashier, "/visits/" + id).at("/visit/visitState").asText()).isEqualTo("BOOKED");
        action(cashier, "/visits/" + id + "/transition", "cancel");
    }

    @Test
    void switchingAndRevocationCannotLeaveAUsableFamilyCode() throws Exception {
        var owner = create();
        var member = create();
        String cashier = role("REG");
        long id = book(member.token());
        var ownCode = issue(owner.token());
        String invitation = post(member.token(), "/account/invite", Map.of()).asText();
        post(owner.token(), "/account/link", Map.of("code", invitation));
        String delegated = post(owner.token(), "/account/switch", Map.of("card", member.id()))
                .get("token").asText();
        expect(cashier, "POST", CARD + "read", ownCode, 409);
        var read = post(cashier, CARD + "read", issue(delegated));
        assertThat(read.path("delegated").asBoolean()).isTrue();
        assertThat(read.at("/bookings/0/id").asLong()).isEqualTo(id);
        expect(member.token(), "DELETE", "/account/family/" + owner.id() + "?trustee=true", null, 200);
        expect(delegated, "POST", CARD + "issue", Map.of(), 401);
        expect(cashier, "POST", CARD + "check-in", confirmation(read, id), 409);
        post(member.token(), "/appointments/" + id + "/check-in", Map.of("revision", 1));
        action(member.token(), "/visits/" + id + "/transition", "cancel");
    }

    @Test
    void manualReadRequiresInPersonConfirmationAndAnExactName() throws Exception {
        var holder = create();
        String cashier = role("REG");
        long id = book(holder.token());
        var input = Map.of("card", holder.id(), "name", "测试就诊码", "confirmed", true);
        expect(cashier, "POST", CARD + "read", Map.of("card", holder.id(), "name", "测试就诊码"), 409);
        expect(cashier, "POST", CARD + "read",
                Map.of("card", holder.id(), "name", "不同姓名", "confirmed", true), 409);
        var abandoned = post(cashier, CARD + "read", input);
        post(cashier, CARD + "cancel", Map.of("proof", abandoned.path("proof").asText()));
        expect(cashier, "POST", CARD + "check-in", confirmation(abandoned, id), 409);
        var read = post(cashier, CARD + "read", input);
        assertThat(read.path("name").asText()).isEqualTo("测＊");
        post(cashier, CARD + "check-in", confirmation(read, id));
        action(holder.token(), "/visits/" + id + "/transition", "cancel");
    }

    @Test
    void concurrentReadersCannotReuseTheSameDisplayedCode() throws Exception {
        var holder = create();
        var code = issue(holder.token());
        String first = role("REG"), second = role("REG");
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            List<Callable<Integer>> calls = List.of(() -> {
                start.await(3, TimeUnit.SECONDS);
                return run(first, "POST", CARD + "read", code).getResponse().getStatus();
            }, () -> {
                start.await(3, TimeUnit.SECONDS);
                return run(second, "POST", CARD + "read", code).getResponse().getStatus();
            });
            var results = pool.invokeAll(calls);
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void switchingTheSameSessionTwiceCanOnlyCreateOneReplacement() throws Exception {
        var holder = create();
        var code = issue(holder.token());
        var pool = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        Callable<Integer> switchCard = () -> {
            start.await(3, TimeUnit.SECONDS);
            return run(holder.token(), "POST", "/account/switch", Map.of("card", holder.id()))
                    .getResponse().getStatus();
        };
        try {
            var replies = pool.invokeAll(List.of(switchCard, switchCard));
            assertThat(List.of(replies.get(0).get(), replies.get(1).get())).containsExactlyInAnyOrder(200, 401);
        } finally {
            pool.shutdownNow();
        }
        expect(role("REG"), "POST", CARD + "read", code, 409);
    }
}

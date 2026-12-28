package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** Exercise competing requests through separate sessions and ordinary HTTP controllers. */
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:arrivalRace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
class ArrivalConcurrencyTest extends ClinicSupport {
    @Autowired JdbcTemplate db;

    private record Ticket(String patient, long id, int number, int revision) {
        String detail() { return "/visits/" + id; }
        String act() { return detail() + "/transition"; }
        String arrival() { return "/appointments/" + id + "/check-in"; }
        Map<String, Integer> ack() { return Map.of("revision", revision); }
    }

    private Ticket book(int doctor) throws Exception {
        var pass = "Sample-" + key();
        var card = post("", "/account/register", Map.of("idNumber", testIdentity(27, "女"),
            "name","到院演练","gender","女","age",27,"password",pass,"confirmed",true));
        var p = post("", "/login", Map.of("account",card.path("card").asText(),"password",pass))
            .path("token").asText();
        var request = new HashMap<>(registration(doctor, today));
        request.put("slot", "WALK_IN");
        var v = admit(p,request).path("visit");
        assertThat(v.path("visitState").asText()).isEqualTo("BOOKED");
        return new Ticket(p,v.path("id").asLong(),v.path("queueNo").asInt(),v.path("bookingRevision").asInt());
    }

    private List<Integer> race(Callable<Integer> a, Callable<Integer> b) throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            var x = workers.submit(() -> { start.await(5,TimeUnit.SECONDS); return a.call(); });
            var y = workers.submit(() -> { start.await(5,TimeUnit.SECONDS); return b.call(); });
            return List.of(x.get(15,TimeUnit.SECONDS), y.get(15,TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
    }

    private int submit(String token, String path, Object payload) throws Exception {
        return run(token, "POST", path, payload).getResponse().getStatus();
    }

    private JsonNode visit(Ticket t) throws Exception {
        return get(t.patient(), t.detail()).path("visit");
    }

    private void singleCharge(Ticket t) throws Exception {
        var detail = get(t.patient(), t.detail());
        assertThat(detail.path("receipts").size()).isOne();
        assertThat(detail.at("/receipts/0/amount").asInt()).isPositive();
        assertThat(detail.at("/visit/queueNo").asInt()).isEqualTo(t.number());
    }

    @Test
    void phoneAndScannedVisitCardEnqueueOnce() throws Exception {
        var t = book(4);
        String reg = role("REG"), prefix = "/account/card/";
        var code = post(t.patient(), prefix + "issue", Map.of()).path("code").asText();
        var check = post(reg, prefix + "read", Map.of("code",code));
        var consent = Map.of("proof",check.path("proof").asText(), "visitId",t.id(),
            "revision",t.revision(),"confirmed",true);
        var outcomes = race(() -> submit(t.patient(), t.arrival(), t.ack()),
                () -> submit(reg, prefix+"check-in",consent));
        assertThat(outcomes).containsExactlyInAnyOrder(200,409);
        var waiting = visit(t);
        assertThat(waiting.path("visitState").asText()).isEqualTo("WAITING");
        assertThat(waiting.path("checkedInAt").isTextual()).isTrue();
        assertThat(waiting.path("queueRank").asInt()).isPositive();
        expect(t.patient(),"POST",t.arrival(),t.ack(),409);
        expect(reg,"POST",prefix+"check-in",consent,409);
        assertThat(visit(t).path("queueRank")).isEqualTo(waiting.path("queueRank"));
        assertThat(db.queryForObject("""
                SELECT COUNT(*) FROM audit_event WHERE register_id=?
                AND activity IN ('窗口报到 · 进入候诊','到院报到 · 进入候诊')
                """,Integer.class,t.id())).isOne();
        singleCharge(t);
        action(reg, t.act(), "cancel");
    }

    @Test
    void twoArrivalsGetDifferentRanksAndOnlyOneCallCanStayActive() throws Exception {
        var a = book(8);
        var b = book(8);
        String first = role("D008"), second = role("D008");
        assertThat(race(() -> submit(a.patient(),a.arrival(),a.ack()),
            () -> submit(b.patient(),b.arrival(),b.ack()))).containsOnly(200);
        int rankA = visit(a).path("queueRank").asInt();
        int rankB = visit(b).path("queueRank").asInt();
        assertThat(rankA).isPositive().isNotEqualTo(rankB);
        assertThat(rankB).isPositive();
        assertThat(Math.abs(visit(a).path("ahead").asInt()-visit(b).path("ahead").asInt())).isOne();
        var call = Map.of("action","call");
        var calls = race(() -> submit(first,a.act(),call), () -> submit(second,b.act(),call));
        assertThat(calls).containsExactlyInAnyOrder(200,409);
        Ticket called = calls.get(0)==200 ? a : b;
        Ticket other = called==a ? b : a;
        assertThat(visit(called).path("visitState").asText()).isEqualTo("CALLED");
        assertThat(visit(other).path("visitState").asText()).isEqualTo("WAITING");
        int position = visit(other).path("ahead").asInt();
        action(first,called.act(),"call");
        assertThat(visit(other).path("ahead").asInt()).isEqualTo(position);
        action(first,called.act(),"skip");
        expect(second,"POST",called.act(),Map.of("action","skip"),409);
        var back = visit(called);
        assertThat(back.path("visitState").asText()).isEqualTo("WAITING");
        assertThat(back.path("skippedCount").asInt()).isOne();
        assertThat(back.path("queueRank").asInt()).isGreaterThan(Math.max(rankA,rankB));
        assertThat(visit(other).path("ahead").asInt()).isEqualTo(position - 1);
        singleCharge(a);
        singleCharge(b);
        action(a.patient(),a.act(),"cancel");
        action(b.patient(),b.act(),"cancel");
    }

    @Test
    void suspendedRoomCannotAcceptStaleConfirmationEvenAfterAReopen() throws Exception {
        var t = book(1);
        String manager = role("M001"), reg = role("REG"), doctor = role("D001");
        String path = "/appointments/closure";
        post(t.patient(),t.arrival(),t.ack());
        action(doctor,t.act(),"call");
        var suspend = Map.of("doctorId",1,"day",today,"reason","模拟停诊","suspended",true,"revision",0);
        var change = expect(manager,"PUT",path,suspend,200);
        int revision;
        try {
            var closed = visit(t);
            revision = closed.path("bookingRevision").asInt();
            assertThat(revision).isGreaterThan(t.revision());
            assertThat(closed.path("arrivalStatus").asText()).isEqualTo("SUSPENDED");
            assertThat(closed.path("visitState").asText()).isEqualTo("BOOKED");
            for (var row : get("", "/screen")) assertThat(row.path("queueNo").asInt()).isNotEqualTo(t.number());
            expect(t.patient(),"POST",t.arrival(),t.ack(),409);
            expect(reg,"POST",t.arrival(),Map.of("revision",revision),409);
            expect(doctor,"POST",t.act(),Map.of("action","start"),409);
        } finally {
            expect(manager,"PUT",path,Map.of("doctorId",1,"day",today,"revision",change.path("revision").asInt(),
                "suspended",false),200);
        }
        expect(t.patient(),"POST",t.arrival(),t.ack(),409);
        var updated = post(t.patient(), t.arrival(), Map.of("revision",revision));
        assertThat(updated.path("visitState").asText()).isEqualTo("WAITING");
        singleCharge(t);
        action(reg,t.act(),"cancel");
    }
}

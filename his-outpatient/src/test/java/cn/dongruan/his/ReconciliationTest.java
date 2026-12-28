package cn.dongruan.his;

import static org.assertj.core.api.Assertions.*;
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

class ReconciliationTest extends ClinicSupport {
    private static final String PATH = "/receipts/reconciliations";

    private Map<String,Object> preview(String token, String scope) throws Exception {
        var history = get(token, PATH + "?scope=" + scope + "&day=" + today);
        List<Long> ids = new ArrayList<>();
        for (var r : get(token, "/receipts?day=" + today)) {
            var origin = "ORIGIN".equals(scope) && r.path("amount").asInt() < 0;
            if (scope.equals("ALL") || r.path(origin ? "sourceActor" : "actor").asText().endsWith(" · R001"))
                ids.add(r.get("id").asLong());
        }
        var body = new LinkedHashMap<String,Object>();
        body.put("day", today);
        body.put("scope", scope);
        body.put("previousId", history.isEmpty() ? 0L : history.path(0).path("id").asLong());
        body.put("ids", ids);
        body.put("countedFen", 0);
        body.put("note", "模拟核对");
        body.put("requestKey", key());
        return body;
    }

    @Test
    void staleSnapshotAndDuplicateSaveCannotMisstateACashCount() throws Exception {
        String reg = role("REG"), doctor = role("DOCTOR");
        var old = preview(reg,"MINE");
        var q = new HashMap<>(signup(registration(2,today)));
        q.put("channel","CASH");
        String payment = checkout(reg,q);
        int amount = pay(reg,payment).at("/trade/amount").asInt();
        assertThat(amount).isPositive();
        expect(reg, "POST", PATH, old, 409);
        String history = PATH + "?day=" + today + "&scope=MINE";
        expect(doctor,"GET",history,null,403);
        var body = preview(reg,"MINE");
        int expected = 0;
        for (var r : get(reg, "/receipts?day=" + today)) {
            if (r.path("actor").asText().endsWith(" · R001") && r.path("payChannel").asText().equals("CASH"))
                expected += r.path("amount").asInt();
        }
        body.put("countedFen",expected-15);
        body.put("note","  ");
        expect(reg,"POST",PATH,body,400);
        body.put("note","少收十五分，交班复核");
        expect(doctor,"POST",PATH,body,403);
        var first = post(reg,PATH,body);
        assertThat(first.path("cashFen").asInt()).isEqualTo(expected);
        assertThat(first.path("differenceFen").asInt()).isEqualTo(-15);
        assertThat(post(reg,PATH,body).get("id")).isEqualTo(first.get("id"));
        body.put("countedFen",expected);
        expect(reg,"POST",PATH,body,409);
        body.put("requestKey",key());
        expect(reg,"POST",PATH,body,409);
        body.put("previousId",first.get("id").asLong());
        body.put("note","交班复点无误");
        var second = post(reg,PATH,body);
        assertThat(second.get("differenceFen").asInt()).isZero();
        var list = get(reg,history);
        assertThat(list.get(0).get("id")).isEqualTo(second.get("id"));
        assertThat(list.get(1).get("note").asText()).contains("十五分");
        assertThat(list.toString()).doesNotContain("模拟苏南","tradeNo","patientId");
    }

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.jdbc.core.JdbcTemplate db;

    @Test
    void originalCounterAndCashHandlerDifferForPharmacyReturnsEvenAcrossMidnight() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR"), pharm = role("PHARMACY");
        // Each scope has an independent opening amount in the shared clinic fixture.
        long beforeMine = post(reg,PATH,preview(reg,"MINE")).path("cashFen").asLong();
        long beforeOrigin = post(reg,PATH,preview(reg,"ORIGIN")).path("cashFen").asLong();
        long beforeAll = post(reg,PATH,preview(reg,"ALL")).path("cashFen").asLong();
        var first = preview(reg,"ORIGIN");
        var registration = new HashMap<>(signup(registration(2,today)));
        registration.put("channel","CASH");
        String payment = checkout(reg,registration);
        int admission = pay(reg,payment).at("/trade/amount").asInt();
        assertThat(admission).isPositive();
        var ticket = post(reg,payment + "/ticket",Map.of());
        long id = ticket.at("/visit/id").asLong();
        String path = "/visits/" + id;
        action(doc, path + "/transition", "start");
        expect(doc, "PUT", path + "/note", Map.of("revision",0,"complaint","模拟","diagnosis","模拟"),200);
        post(doc, path + "/diagnosis", Map.of("revision",1));
        String rx = order(doc, path,"RX",1);
        charge(reg,rx,"CASH");
        dispenseRx(pharm, rx);
        post(pharm,rx,Map.of("action","return","text","模拟退款"));
        var receipts = get(reg,path).get("receipts");
        int fee=0;
        for (var r:receipts) if (r.path("amount").asInt()<0) {
            fee=-r.path("amount").asInt();
            assertThat(r.path("actor").asText()).endsWith(" · P001");
            assertThat(r.path("sourceActor").asText()).endsWith(" · R001");
        }
        assertThat(fee).isPositive();
        expect(reg,"POST",PATH,first,409);
        var byHandler = preview(reg,"MINE");
        var byOrigin = preview(reg,"ORIGIN");
        var stale = new HashMap<>(byOrigin);
        stale.put("ids",byHandler.get("ids"));
        expect(reg,"POST",PATH,stale,409);
        long cash = post(reg,PATH,byHandler).path("cashFen").asLong();
        var result = post(reg,PATH,byOrigin);
        assertThat(cash-beforeMine).isEqualTo(admission+fee);
        assertThat(result.path("cashFen").asLong()-beforeOrigin).isEqualTo(admission);
        assertThat(post(reg,PATH,preview(reg,"ALL")).path("cashFen").asLong()-beforeAll).isEqualTo(admission);
        assertThat(get(reg,PATH+"?day="+today+"&scope=ORIGIN").path(0).get("id")).isEqualTo(result.get("id"));
        // Put only this charge on yesterday's ledger. The credit still belongs to R001 today.
        db.update("UPDATE expense_records SET issued_at=?,created_at=? WHERE register_id=? AND amount>0 AND order_id>0",
                today.minusDays(1).atTime(23,58),today.minusDays(1).atTime(23,59),id);
        var next = post(reg,PATH,preview(reg,"ORIGIN"));
        assertThat(next.path("cashFen").asLong()-beforeOrigin).isEqualTo(admission-fee);
    }

    @Test
    void onlineRegistrationRefundAtCounterBelongsToRefundDayButNeverToDrawerCash() throws Exception {
        String reg = role("REG"), password = "Testonly-" + key();
        var account = post("", "/account/register", Map.of("idNumber", testIdentity(26, "女"), "name","代退测试","age",26,"gender","女",
                "password",password,"confirmed",true));
        String patient = post("", "/login", Map.of("account",account.path("card").asText(),"password",password))
                .path("token").asText();
        // An empty scope cannot be signed. Establish a known counter entry even in an isolated run.
        var openingCash = new HashMap<>(signup(registration(2,today)));
        openingCash.put("channel", "CASH");
        pay(reg, checkout(reg, openingCash));
        String[] scopes = {"MINE","ORIGIN","ALL"};
        var opening = new HashMap<String, JsonNode>();
        for (var scope : scopes) opening.put(scope, post(reg,PATH,preview(reg,scope)));

        var draft = new HashMap<>(registration(8,today));
        draft.put("slot", "WALK_IN");
        long id = admit(patient,draft).at("/visit/id").asLong();
        // Only move this synthetic H2 charge. Exercise the actual cancellation and refund path today.
        assertThat(db.update("UPDATE expense_records SET issued_at=?,created_at=? WHERE register_id=? AND amount>0",
                today.minusDays(1).atTime(23,58),today.minusDays(1).atTime(23,59),id)).isOne();
        action(reg, "/visits/" + id + "/transition", "cancel");
        JsonNode charge = null;
        for (var row : get(reg, "/receipts?day="+today.minusDays(1))) {
            if (row.path("registerId").asLong() == id) charge = row;
        }
        assertThat(charge).isNotNull();
        assertThat(charge.path("payChannel").asText()).isEqualTo("WECHAT");
        assertThat(charge.path("amount").asInt()).isEqualTo(2500);
        var refunds = new ArrayList<JsonNode>();
        for (var row : get(reg, "/receipts?day="+today)) {
            if (row.path("registerId").asLong() == id) refunds.add(row);
        }
        assertThat(refunds).hasSize(1);
        var refund = refunds.get(0);
        assertThat(refund.path("amount").asInt()).isEqualTo(-2500);
        assertThat(refund.path("actor").asText()).endsWith(" · R001");
        assertThat(refund.path("sourceActor")).isEqualTo(charge.path("actor"));
        assertThat(refund.path("originalNo").asText()).isNotBlank().isEqualTo(charge.path("tradeNo").asText());
        for (var scope : scopes) {
            var before = opening.get(scope);
            var after = post(reg, PATH, preview(reg, scope));
            assertThat(after.path("cashFen")).as(scope).isEqualTo(before.path("cashFen"));
            assertThat(after.path("paidFen")).as(scope).isEqualTo(before.path("paidFen"));
            long delta = after.path("refundedFen").asLong() - before.path("refundedFen").asLong();
            assertThat(delta).as(scope).isEqualTo("ORIGIN".equals(scope) ? 0 : 2500);
        }
    }

    @Test
    void wholeHospitalAndPersonalStatementsAreIndependent() throws Exception {
        String reg=role("REG"), root=role("ROOT");
        var full=preview(reg,"ALL");
        var held=post(reg, PATH, full);
        assertThat(held.path("lines").asInt()).isGreaterThan(120);
        assertThat(held.path("actor").asText()).endsWith("R001");
        String history = PATH + "?day=" + today + "&scope=ALL";
        assertThat(get(root,history).path(0).path("id")).isEqualTo(held.path("id"));
        expect(root,"POST",PATH,full,403);
        expect(reg,"GET",PATH + "?day=" + today + "&scope=R025",null,400);
        full.put("day",today.plusDays(1));
        expect(reg,"POST",PATH,full,400);
    }
}

package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CombinedCheckoutTest extends ClinicSupport {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    record Case(String owner, String path, long id, String first, String second) {
        long item(String url) {
            return Long.parseLong(url.substring(url.lastIndexOf('/') + 1));
        }
        List<Long> ids() {
            return List.of(item(first), item(second));
        }
        Object bill(String key, List<Long> items) {
            return Map.of("registerId", id, "orderIds", items, "channel", "WECHAT", "requestKey", key);
        }
    }
    private Case encounter(String reg, String doctor) throws Exception {
        JsonNode t = admit(reg, registration(2, today));
        String patient = loginPatient(t);
        long id = t.at("/visit/id").asLong();
        String path = "/visits/" + id;
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("revision", 0, "complaint", "模拟挂号", "diagnosis", "模拟"),
                200);
        return new Case(patient, path, id, order(doctor, path, "CHECK", 1), order(doctor, path, "LAB", 5));
    }
    @Test
    void settleOnceAndRefundOneItemWithItsOwnOriginalReceipt() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR");
        Case v = encounter(reg, doc);
        Object body = v.bill(key(), v.ids());
        JsonNode open = post(v.owner, "/payments", body);
        String path = "/payments/" + open.at("/trade/tradeNo").asText();
        assertThat(open.at("/trade/amount").asInt()).isEqualTo(15200);
        assertThat(checkout(v.owner, body)).isEqualTo(path);
        expect(reg, "POST", "/payments", bill(v.second, "CASH"), 409);
        expect(doc, "POST", "/payments", body, 403);
        assertThat(pay(v.owner, path).at("/trade/amount").asInt()).isEqualTo(15200);
        assertThat(pay(v.owner, path).at("/trade/amount").asInt()).isEqualTo(15200);
        assertThat(get(v.owner, v.path).path("receipts")).hasSize(3);
        expect(v.owner, "POST", path + "/ticket", Map.of(), 409);
        action(reg, v.second, "refund");
        expect(reg, "POST", v.second, Map.of("action", "refund"), 409);
        var receipts = get(v.owner, v.path).path("receipts");
        assertThat(receipts).hasSize(4);
        String bundle = open.at("/trade/tradeNo").asText();
        String log = "/payments?day=" + today + "&term=" + bundle;
        var settled = get(reg, log + "&timeBasis=SETTLED").path("rows");
        assertThat(settled).hasSize(3);
        for (var line : settled) assertThat(line.path("bundleNo").asText()).isEqualTo(bundle);
        for (var r : receipts) if (r.path("orderId").asLong() > 0)
            assertThat(r.path("bundleNo").asText()).isEqualTo(bundle);
        // Simulate a checkout opened just before midnight and settled afterwards.
        jdbc.update("UPDATE expense_records SET issued_at=? WHERE register_id=? AND amount>0 AND order_id>0",
                today.atStartOfDay().minusSeconds(30), v.id);
        assertThat(get(reg, log).path("rows")).hasSize(1);
        assertThat(get(reg, log + "&timeBasis=SETTLED").path("rows")).hasSize(3);
        assertThat(get(reg, "/payments?day="+today.minusDays(1)+"&term="+bundle).path("rows")).hasSize(2);
        expect(reg,"GET",log + "&timeBasis=SETTLED&state=PENDING",null,400);
        expect(reg,"GET",log + "&timeBasis=BAD",null,400);
        int net = 0;
        String original = "", credited = "";
        for (var r : receipts) {
            net += r.path("amount").asInt();
            if (r.path("orderId").asLong() == v.item(v.second)) {
                if (r.path("amount").asInt() < 0)
                    credited = r.path("originalNo").asText();
                else
                    original = r.path("tradeNo").asText();
            }
        }
        assertThat(original).startsWith("GP").isEqualTo(credited);
        assertThat(net).isEqualTo(14600);
        assertThat(get(v.owner, v.path).at("/orders/1/orderState").asText()).isEqualTo("PAID");
    }

    @Test
    void voidCancelsWholePendingBundleAndNoCrossVisitOrDuplicateLines() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR");
        Case v = encounter(reg, doc), other = encounter(reg, doc);
        expect(other.owner, "POST", "/payments", v.bill(key(), v.ids()), 403);
        expect(reg, "POST", "/payments", v.bill(key(), List.of(v.item(v.first), v.item(other.first))), 409);
        expect(reg, "POST", "/payments", v.bill(key(), List.of(v.item(v.first), v.item(v.first))), 400);
        var path = checkout(v.owner, v.bill(key(), v.ids()));
        action(doc, v.second, "void");
        assertThat(post(v.owner, path + "/simulate", Map.of("result", "SUCCESS")).at("/trade/payState").asText())
                .isEqualTo("CANCELLED");
        assertThat(get(v.owner, v.path).path("receipts")).hasSize(1);
        charge(reg, v.first, "CASH");
        assertThat(get(v.owner, v.path).path("receipts")).hasSize(2);
        String second = checkout(reg, other.bill(key(), other.ids()));
        action(reg, second + "/cancel", "cancel");
        charge(other.owner, other.second, "ALIPAY");
    }

    @Test
    void groupFailureAndLogoutUnlockAllParts() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR");
        Case v = encounter(reg, doc);
        String stale = checkout(reg, v.bill(key(), v.ids()));
        assertThat(post(reg, stale + "/simulate", Map.of("result", "FAILED")).at("/trade/payState").asText())
                .isEqualTo("FAILED");
        String path = checkout(v.owner, v.bill(key(), v.ids()));
        String link = get(v.owner, path).path("scanKey").asText();
        action(v.owner, "/logout", "logout");
        expect("", "POST", "/simulator/submit", Map.of("token", link, "result", "SUCCESS"), 404);
        var next = checkout(reg, v.bill(key(), v.ids()));
        assertThat(get(reg, next).at("/trade/amount").asInt()).isEqualTo(15200);
        String scan = get(reg, next).path("scanKey").asText();
        assertThat(post("", "/simulator/submit", Map.of("token", scan, "result", "SUCCESS")).get("amount").asInt())
                .isEqualTo(15200);
        assertThat(get(reg, v.path).path("receipts")).hasSize(3);
    }
}

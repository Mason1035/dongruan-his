package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderDocumentTest extends ClinicSupport {
    record Case(String patient, String doctor, String path) {}
    private Case create() throws Exception {
        String doctor = role("DOCTOR");
        var t = admit(role("REG"), registration(2, today));
        String p = loginPatient(t), path = "/visits/" + t.at("/visit/id").asLong();
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("complaint", "模拟", "diagnosis", "教学", "revision", 0),
                200);
        return new Case(p, doctor, path);
    }
    private Map<String, String> row(String name, String value, String low, String high) {
        return Map.of("name", name, "value", value, "unit", "U", "low", low, "high", high, "flag", "NORMAL");
    }
    @Test
    void labRangesAndDisclosureAreCheckedAtTheServer() throws Exception {
        var v = create();
        String lab = role("LAB"), line = order(v.doctor, v.path, "LAB", 5);
        charge(v.patient, line, "WECHAT");
        var invalid = Map.of("action", "report", "text", "模拟", "readings", List.of(row("甲", "2", "5", "3")));
        expect(lab, "POST", line, invalid, 409);
        assertThat(get(v.patient, v.path).at("/orders/0/orderState").asText()).isEqualTo("PAID");
        var items =
                List.of(row("甲", "5.2", "1.01", "5.1"), row("乙", "-0.02", "0", "1"), row("丙", "2", "1", "2"));
        var report = Map.of("action", "report", "text", "模拟", "readings", items);
        expect(role("CHECK"), "POST", line, report, 403);
        post(lab, line, report);
        var detail = get(v.patient, v.path).at("/orders/0/document");
        assertThat(detail.at("/readings/0/flag").asText()).isEqualTo("HIGH");
        assertThat(detail.at("/readings/1/flag").asText()).isEqualTo("LOW");
        assertThat(detail.at("/readings/2/flag").asText()).isEqualTo("NORMAL");
        assertThat(get(v.doctor, v.path).at("/orders/0/document")).isEqualTo(detail);
        assertThat(get(role("REG"), v.path).at("/orders/0/document").isNull()).isTrue();
        expect(lab, "POST", line, report, 409);
    }

    @Test
    void reviewRefundAndReturnHaveDifferentStockEffectsAndRequireReasons() throws Exception {
        var v = create();
        String ph = role("PHARMACY");
        post(v.doctor, v.path + "/diagnosis", Map.of("revision", 1));
        var usage = Map.of("route", "模拟用法", "dose", "教学量", "frequency", "模拟频次", "days", 2);
        Long rejected = null;
        for (String command : List.of("reject", "return")) {
            var bodyRx = new java.util.HashMap<String,Object>(Map.of("kind", "RX", "itemId", 1,
                    "quantity", 1, "usage", usage, "requestKey", key(), "reviewed", true, "noteRevision", 2));
            if (rejected != null) bodyRx.put("replacesId", rejected);
            post(v.doctor, v.path + "/orders", bodyRx);
            var entry = get(v.patient, v.path).at("/orders/0");
            assertThat(entry.at("/document/usage/days").asInt()).isEqualTo(2);
            String line = v.path + "/orders/" + entry.get("id").asLong();
            var stock = get(ph, "/board").at("/drugs/0");
            charge(v.patient, line, "WECHAT");
            boolean returned = command.equals("return");
            if (returned)
                dispenseRx(ph, line);
            expect(ph, "POST", line, Map.of("action", command), 400);
            var body = Map.of("action", command, "text", "课堂核对");
            expect(v.patient, "POST", line, body, 403);
            post(ph, line, body);
            expect(ph, "POST", line, body, 409);
            if (!returned) rejected = entry.get("id").asLong();
            var revised = get(v.patient, v.path).at("/orders/0");
            assertThat(revised.at("/document/usage/days").asInt()).isEqualTo(2);
            assertThat(revised.at("/document/reason").asText()).isEqualTo("课堂核对");
            assertThat(revised.at("/document/decision").asText()).isEqualTo(returned ? "RETURNED" : "REJECTED");
            assertThat(revised.path("orderState").asText()).isEqualTo(returned ? "RETURNED" : "REFUNDED");
            assertThat(get(ph, "/board").at("/drugs/0")).isEqualTo(stock);
        }
        assertThat(get(v.patient, v.path).get("receipts")).hasSize(5);
    }
}

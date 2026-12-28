package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class CrossDayTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    @Autowired AppointmentService service;

    private void previousDay(long id) {
        db.update("UPDATE register SET visit_day=?,queue_no=? WHERE id=?", today.minusDays(1), 120000 + id, id);
    }
    private int size(JsonNode board, String field, long id) {
        return (int) StreamSupport.stream(board.path(field).spliterator(), false)
                .filter(row -> row.path(field.endsWith("rders") ? "registerId" : "id").asLong() == id)
                .count();
    }

    @Test
    void neverClassifyAnArrivedPatientAsAbsentAndAllowWindowRefund() throws Exception {
        String reg = role("REG");
        for (String state : new String[] {"WAITING", "CALLED"}) {
            var ticket = admit(reg, registration(3, today));
            String patient = loginPatient(ticket);
            long id = ticket.at("/visit/id").asLong();
            String path = "/visits/" + id;
            previousDay(id);
            db.update("UPDATE register SET visit_state=? WHERE id=?", state, id);
            service.closeUnreported();
            service.closeUnreported();
            assertThat(get(patient, path).at("/visit/visitState").asText()).isEqualTo("EXPIRED");
            expect(patient, "POST", path + "/transition", Map.of("action", "cancel"), 409);
            action(reg, path + "/transition", "cancel");
            assertThat(get(patient, path).get("receipts")).hasSize(2);
            expect(reg, "POST", path + "/transition", Map.of("action", "cancel"), 409);
        }
    }

    @Test
    void showOpenItemsOnlyInOwnerInboxesAndKeepTodayAggregatesSeparate() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR"), lab = role("LAB"), check = role("CHECK");
        var ticket = admit(reg, registration(2, today));
        long id = ticket.at("/visit/id").asLong();
        String path = "/visits/" + id;
        action(doc, path + "/transition", "start");
        expect(doc, "PUT", path + "/note", Map.of("revision", 0, "complaint", "模拟跨日"), 200);
        String imaging = order(doc, path, "CHECK", 1), blood = order(doc, path, "LAB", 5);
        charge(reg, imaging, "CASH");
        previousDay(id);
        service.closeUnreported();
        var bill = get(reg, "/board");
        assertThat(size(bill, "visits", id)).isZero();
        assertThat(size(bill, "orders", id)).isZero();
        assertThat(size(bill, "carryVisits", id)).isOne();
        assertThat(size(bill, "carryOrders", id)).isEqualTo(2);
        for (var line : bill.path("carryOrders")) {
            assertThat(line.path("instruction").asText("")).isEmpty();
            assertThat(line.path("report").asText("")).isEmpty();
        }
        assertThat(size(get(doc, "/board"), "carryVisits", id)).isOne();
        for (String user : new String[] {"D001", "P001", "T001", "M001", "1"}) {
            var outside = get(role(user), "/board");
            assertThat(size(outside, "carryVisits", id)).isZero();
            assertThat(size(outside, "carryOrders", id)).isZero();
        }
        assertThat(size(get(check, "/board"), "carryOrders", id)).isOne();
        assertThat(size(get(lab, "/board"), "carryOrders", id)).isOne();
        assertThat(get(reg, "/board?day=" + today.minusDays(1)).has("carryOrders")).isFalse();
        expect(lab, "POST", imaging, Map.of("action", "report", "text", "拒绝跨岗"), 403);
        post(check, imaging, Map.of("action", "report", "text", "检查完成"));
        charge(reg, blood, "CASH");
        post(lab, blood, Map.of("action", "report", "text", "检验完成"));
        for (String token : new String[] {reg, check, lab}) {
            var board = get(token, "/board");
            assertThat(size(board, "carryVisits", id)).isZero();
            assertThat(size(board, "carryOrders", id)).isZero();
        }
        assertThat(size(get(doc, "/board"), "carryVisits", id)).isOne();
        assertThat(size(get(doc, "/board"), "carryOrders", id)).isEqualTo(2);
    }
}

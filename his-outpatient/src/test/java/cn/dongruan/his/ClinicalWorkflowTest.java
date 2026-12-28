package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:clinicalV3;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class ClinicalWorkflowTest extends ClinicSupport {
    record Session(String doctor, String cashier, String patient, String path) {}

    private Session start(boolean save) throws Exception {
        String doc = role("D004"), reg = role("REG");
        var ticket = admit(reg, registration(4, today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doc, path + "/transition", "start");
        if (save)
            expect(doc, "PUT", path + "/note",
                    Map.of("complaint", "模拟主诉", "diagnosis", "课堂演示", "revision", 0), 200);
        return new Session(doc, reg, loginPatient(ticket), path);
    }

    private Map<String, Object> step(String action, int revision) {
        return Map.of("action", action, "revision", revision);
    }

    private void noQuick(String actor, String line) throws Exception {
        expect(actor, "POST", line, Map.of("action", "report", "text", "不得跳过分步执行"), 409);
    }

    @Test
    void scheduledExamsRequireIndependentReviewAndKeepPreliminaryDataPrivate() throws Exception {
        Session s = start(true);
        String c1 = role("C001"), c2 = role("C002"), lab = role("LAB");
        String line = order(s.doctor, s.path, "CHECK", 1), work = line + "/workflow";
        expect(c1, "POST", work, step("scheduleNow", 0), 409);
        charge(s.patient, line, "WECHAT");
        for (String other : List.of(s.patient, s.doctor, s.cashier, lab, role("M001"), role("P001"))) {
            expect(other, "GET", work, null, 403);
            expect(other, "POST", work, step("scheduleNow", 0), 403);
        }
        assertThat(get(c1, work).path("stage").asText()).isEqualTo("READY");
        expect(c1, "POST", work, Map.of("action", "schedule", "revision", 0,
                "appointmentAt", today.minusDays(1).atTime(8, 0).toString()), 409);
        String tomorrow = today.plusDays(1).atTime(10, 0).toString();
        post(c1, work, Map.of("action", "schedule", "revision", 0, "appointmentAt", tomorrow));
        assertThat(get(s.patient, "/board").at("/orders/0/progress/appointmentAt").asText()).startsWith(tomorrow);
        expect(c1, "POST", work, Map.of("action", "submit", "revision", 1, "text", "尚未检查"), 409);
        noQuick(c1, line);
        post(c1, work, step("scheduleNow", 1));
        expect(c1, "POST", work, Map.of("action", "submit", "revision", 2,
                "text", "非法影像", "imageCode", "https://invalid.example/test"), 409);
        post(c1, work, Map.of("action", "submit", "revision", 2, "text", "模拟待审初稿", "imageCode", "RINGS"));
        noQuick(c1, line);
        expect(s.cashier, "POST", line, Map.of("action", "refund"), 409);
        expect(s.doctor, "POST", s.path + "/diagnosis", Map.of("revision", 1), 409);
        for (String user : List.of(s.patient, s.doctor, s.cashier)) {
            assertThat(get(user, s.path).toString()).doesNotContain("模拟待审初稿", "RINGS");
            assertThat(get(user, "/board").toString()).doesNotContain("模拟待审初稿", "RINGS");
        }
        JsonNode cashierView = get(s.cashier, s.path).at("/orders/0");
        assertThat(cashierView.get("progress").isNull()).isTrue();
        assertThat(cashierView.get("refundable").asBoolean()).isFalse();
        assertThat(get(c2, work).path("draftText").asText()).isEqualTo("模拟待审初稿");
        expect(c1, "POST", work, step("approve", 3), 409);
        expect(c2, "POST", work, step("reject", 3), 400);
        post(c2, work, Map.of("action", "reject", "revision", 3, "text", "请补充模拟说明"));
        assertThat(get(c1, work).path("returnReason").asText()).isEqualTo("请补充模拟说明");
        assertThat(get(s.patient, s.path).toString()).doesNotContain("请补充模拟说明");
        expect(s.cashier, "POST", line, Map.of("action", "refund"), 409);
        post(c1, work, Map.of("action", "submit", "revision", 4, "text", "模拟复核定稿", "imageCode", "GRID"));
        expect(c2, "POST", work, step("approve", 3), 409);
        post(c2, work, step("approve", 5));
        expect(c2, "POST", work, step("approve", 5), 409);
        JsonNode result = get(s.patient, s.path).at("/orders/0");
        assertThat(result.path("report").asText()).isEqualTo("模拟复核定稿");
        assertThat(result.at("/progress/imageCode").asText()).isEqualTo("GRID");
        assertThat(result.at("/document/author").asText()).contains("C001");
        assertThat(result.at("/document/reviewedBy").asText()).contains("C002");
        assertThat(get(s.cashier, s.path).toString()).doesNotContain("模拟复核定稿", "GRID");
        post(s.doctor, s.path + "/diagnosis", Map.of("revision", 1));
        action(s.doctor, s.path + "/transition", "finish");
    }

    @Test
    void specimenMustMatchAndExistingLabValidationRollsBackTheWholeStep() throws Exception {
        Session s = start(true);
        String lab = role("LAB");
        String line = order(s.doctor, s.path, "LAB", 5), work = line + "/workflow";
        charge(s.cashier, line, "CASH");
        var issue = Map.of("action", "barcode", "revision", 0, "sampleType", "模拟全血");
        post(lab, work, issue);
        expect(lab, "POST", work, issue, 409);
        String code = get(lab, work).path("barcode").asText();
        assertThat(code).matches("[0-9]{12}");
        noQuick(lab, line);
        expect(lab, "POST", work, Map.of("action", "collect", "revision", 1, "barcode", "123"), 409);
        post(lab, work, Map.of("action", "collect", "revision", 1, "barcode", code));
        noQuick(lab, line);
        expect(s.cashier, "POST", line, Map.of("action", "refund"), 409);
        expect(lab, "POST", work, Map.of("action", "labReport", "revision", 2, "text", "缺指标"), 409);
        var bad = Map.of("name", "指标甲", "value", "3", "unit", "U", "low", "2", "high", "1");
        expect(lab, "POST", work, Map.of("action", "labReport", "revision", 2,
                "text", "倒置参考区间", "readings", List.of(bad)), 409);
        assertThat(get(lab, work).path("stage").asText()).isEqualTo("COLLECTED");
        var row = Map.of("name", "指标甲", "value", "3", "unit", "U", "low", "1", "high", "2", "flag", "LOW");
        post(lab, work, Map.of("action", "labReport", "revision", 2, "text", "模拟检验", "readings", List.of(row)));
        JsonNode report = get(s.patient, s.path).at("/orders/0");
        assertThat(report.at("/document/readings/0/flag").asText()).isEqualTo("HIGH");
        assertThat(report.at("/progress/barcode").asText()).isEqualTo(code);
        assertThat(report.path("orderState").asText()).isEqualTo("DONE");
        assertThat(get(s.cashier, s.path).toString()).doesNotContain("模拟全血", "指标甲");
    }

    @Test
    void treatmentCannotBeCompletedBeforeRecordingOrWithAStaleConfirmation() throws Exception {
        Session s = start(true);
        String tech = role("TREAT"), line = order(s.doctor, s.path, "TREAT", 9), work = line + "/workflow";
        charge(s.patient, line, "ALIPAY");
        expect(tech, "POST", work, step("complete", 0), 409);
        expect(tech, "POST", work, step("scheduleNow", 0), 409);
        post(tech, work, step("signIn", 0));
        expect(s.cashier, "POST", line, Map.of("action", "refund"), 409);
        expect(tech, "POST", work, step("complete", 1), 409);
        post(tech, work, Map.of("action", "record", "revision", 1, "text", "签到后记录"));
        noQuick(tech, line);
        assertThat(get(s.patient, s.path).toString()).doesNotContain("签到后记录");
        post(tech, work, Map.of("action", "record", "revision", 2, "text", "最终模拟处置"));
        expect(tech, "POST", work, step("complete", 2), 409);
        expect(tech, "POST", work, Map.of("action", "complete", "revision", 3, "text", "篡改"), 409);
        post(tech, work, step("complete", 3));
        assertThat(get(s.patient, s.path).at("/orders/0/report").asText()).isEqualTo("最终模拟处置");
        expect(s.cashier, "POST", line, Map.of("action", "refund"), 409);
    }

    private void race(Callable<Integer> a, Callable<Integer> b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier gate = new CyclicBarrier(2);
        try {
            var first = pool.submit(() -> { gate.await(); return a.call(); });
            var second = pool.submit(() -> { gate.await(); return b.call(); });
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void refundCancelsReservationsAndSerializesWithSampleCollection() throws Exception {
        Session s = start(true);
        String lab = role("LAB"), check = role("CHECK");
        String imaging = order(s.doctor, s.path, "CHECK", 1);
        charge(s.cashier, imaging, "CASH");
        post(check, imaging + "/workflow", step("scheduleNow", 0));
        action(s.cashier, imaging, "refund");
        assertThat(get(s.patient, s.path).at("/orders/0/progress/stage").asText()).isEqualTo("CANCELLED");
        expect(check, "POST", imaging + "/workflow", step("scheduleNow", 1), 409);
        String line = order(s.doctor, s.path, "LAB", 5), work = line + "/workflow";
        charge(s.cashier, line, "WECHAT");
        post(lab, work, Map.of("action", "barcode", "revision", 0, "sampleType", "模拟拭子"));
        String code = get(lab, work).get("barcode").asText();
        race(() -> run(s.cashier, "POST", line, Map.of("action", "refund")).getResponse().getStatus(),
                () -> run(lab, "POST", work, Map.of("action", "collect", "revision", 1, "barcode", code))
                        .getResponse().getStatus());
        var detail = get(s.patient, s.path);
        var result = detail.at("/orders/0");
        boolean refunded = "REFUNDED".equals(result.path("orderState").asText());
        assertThat(result.at("/progress/stage").asText()).isEqualTo(refunded ? "CANCELLED" : "COLLECTED");
        assertThat(detail.path("receipts")).hasSize(refunded ? 5 : 4);
    }

    @Test
    void draftIsAccountScopedAndUsesBothDraftAndChartVersions() throws Exception {
        Session s = start(false);
        String draft = s.path + "/draft", note = s.path + "/note", root = role("root");
        var changes = Map.of("history", "私有草稿", "revision", 0, "baseRevision", 0);
        for (String other : List.of(s.cashier, s.patient, role("D002"), role("TREAT"))) {
            expect(other, "PUT", draft, changes, 403);
            expect(other, "GET", draft, null, 403);
            expect(other, "DELETE", draft + "?revision=0", null, 403);
        }
        String secondTab = role("D004");
        race(() -> run(s.doctor, "PUT", draft, changes).getResponse().getStatus(),
                () -> run(secondTab, "PUT", draft, changes).getResponse().getStatus());
        assertThat(get(s.doctor, s.path).at("/draft/history").asText()).isEqualTo("私有草稿");
        assertThat(get(secondTab, draft).get("revision").asInt()).isOne();
        assertThat(get(s.doctor, s.path).get("note").isNull()).isTrue();
        assertThat(get(s.patient, s.path).has("draft")).isFalse();
        assertThat(get(s.cashier, s.path).has("draft")).isFalse();
        assertThat(get(root, s.path).toString()).doesNotContain("私有草稿");
        assertThat(get(s.patient, "/board").toString()).doesNotContain("私有草稿");
        expect(s.doctor, "PUT", note, Map.of("complaint", "不得覆盖", "revision", 0), 409);
        expect(s.doctor, "PUT", note + "?draftRevision=1", Map.of("complaint", "", "revision", 0), 400);
        assertThat(get(s.doctor, draft).get("history").asText()).isEqualTo("私有草稿");
        expect(root, "PUT", note, Map.of("complaint", "正式版本", "revision", 0), 200);
        expect(s.doctor, "PUT", draft, Map.of("revision", 1, "baseRevision", 0, "history", "旧稿"), 409);
        expect(s.doctor, "DELETE", draft + "?revision=0", null, 409);
        expect(s.doctor, "DELETE", draft + "?revision=1", null, 200);
        expect(s.doctor, "PUT", draft, Map.of("revision", 1, "baseRevision", 1, "history", "旧页"), 409);
        expect(s.doctor, "PUT", draft, Map.of("revision", 2, "baseRevision", 1, "diagnosis", "示例"), 200);
        expect(s.doctor, "PUT", note + "?draftRevision=3",
                Map.of("complaint", "已核对", "revision", 1, "diagnosis", "示例"), 200);
        assertThat(get(s.doctor, draft).get("complaint").isNull()).isTrue();
        assertThat(get(s.patient, s.path).at("/note/complaint").asText()).isEqualTo("已核对");
        post(s.doctor, s.path + "/diagnosis", Map.of("revision", 2));
        action(s.doctor, s.path + "/transition", "finish");
        expect(s.doctor, "PUT", draft, changes, 409);
    }

    private Map<String, Object> drug(int id, int quantity) {
        return Map.of("itemId", id, "quantity", quantity, "instruction", "模拟备注",
                "usage", Map.of("route", "教学", "dose", "模拟用量", "frequency", "模拟频次", "days", 3));
    }

    @Test
    @org.springframework.test.context.jdbc.Sql(statements = {
        "UPDATE drug_batch SET quantity=1 WHERE drug_id=7",
        "UPDATE drug_inventory SET quantity=1 WHERE drug_id=7"
    }) // Model the low-stock line explicitly, independent of the current teaching catalogue.
    void prescriptionGroupsArePrivateReviewedAtomicAndIdempotent() throws Exception {
        Session s = start(true);
        String groups = "/rx-groups", issue = s.path + groups, peer = role("D005");
        String title = "教学组合" + key();
        expect(s.patient, "GET", groups, null, 403);
        expect(s.doctor, "PUT", groups, Map.of("title", title, "lines", List.of(drug(1, 1), drug(1, 1))), 409);
        expect(s.doctor, "PUT", groups, Map.of("title", title, "lines", List.of(drug(1, 1), drug(7, 20))), 200);
        long id = get(s.doctor, groups).at("/0/id").asLong();
        assertThat(get(peer, groups).toString()).doesNotContain(title);
        var first = Map.of("id", id, "revision", 1, "noteRevision", 1, "requestKey", key(), "reviewed", true);
        expect(s.doctor, "POST", issue, first, 409);
        post(s.doctor, s.path + "/diagnosis", Map.of("revision", 1));
        var invalid = Map.of("id", id, "revision", 1, "noteRevision", 2, "requestKey", key(), "reviewed", true);
        expect(s.doctor, "POST", issue, invalid, 409);
        assertThat(get(s.patient, s.path).path("orders")).isEmpty();
        var update = Map.of("title", title, "id", id, "revision", 1, "lines", List.of(drug(1, 1), drug(2, 2)));
        expect(peer, "PUT", groups, update, 409);
        expect(s.doctor, "PUT", groups, update, 200);
        expect(s.doctor, "PUT", groups, update, 409);
        expect(s.doctor, "POST", issue, invalid, 409);
        var submit = new HashMap<String, Object>(invalid);
        submit.put("revision", 2);
        submit.put("reviewed", false);
        expect(s.doctor, "POST", issue, submit, 409);
        submit.put("reviewed", true);
        expect(peer, "POST", issue, submit, 403);
        post(s.doctor, issue, submit);
        expect(s.doctor, "POST", issue, submit, 409);
        var orders = get(s.patient, s.path).get("orders");
        assertThat(orders).hasSize(2);
        assertThat(orders.at("/0/document/usage/days").asInt()).isEqualTo(3);
        assertThat(orders.at("/1/orderState").asText()).isEqualTo("UNPAID");
        expect(s.doctor, "PUT", s.path + "/draft", Map.of("revision", 0, "baseRevision", 2, "history", "锁定"), 409);
        expect(peer, "DELETE", groups + "/" + id + "?revision=2", null, 409);
        expect(s.doctor, "DELETE", groups + "/" + id + "?revision=2", null, 200);
        assertThat(get(s.doctor, groups).toString()).doesNotContain(title);
    }
}

package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

class ClinicFlowTest extends ClinicSupport {
    @Test
    void completeVisitAcrossRoles() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR"), pharm = role("PHARMACY");
        var create = registration(2, today);
        var ticket = admit(reg, create);
        expect(reg, "POST", "/visits", create, 409);
        String patient = loginPatient(ticket);
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        assertThat(get(patient, "/board").path("visits")).hasSize(1);
        expect(patient, "GET", "/visits/1", null, 403);
        expect(patient, "GET", path + "/history", null, 403);
        expect(reg, "GET", path + "/history", null, 403);
        expect(patient, "POST", path + "/transition", Map.of("action", "start"), 403);
        action(doc, path + "/transition", "call");
        assertThat(get(patient, path).at("/visit/visitState").asText()).isEqualTo("CALLED");
        action(doc, path + "/transition", "skip");
        action(doc, path + "/transition", "start");
        expect(doc, "POST", path + "/transition", Map.of("action", "start"), 409);
        expect(doc, "POST", path + "/transition", Map.of("action", "finish"), 409);
        var note = Map.of("complaint", "模拟复诊", "diagnosis", "演示病例", "revision", 0);
        expect(doc, "PUT", path + "/note", note, 200);
        var revised = Map.of("complaint", "模拟复诊", "diagnosis", "演示病例二", "revision", 1);
        expect(doc, "PUT", path + "/note", revised, 200);
        expect(doc, "PUT", path + "/note", revised, 409);
        assertThat(get(reg, path).has("note")).isFalse();

        var early = Map.of("kind", "RX", "itemId", 1, "quantity", 1, "requestKey", key(),
                "reviewed", true, "noteRevision",2, "usage",
                Map.of("route","教学途径","dose","仅供演练","frequency","模拟","days",2));
        expect(doc, "POST", path + "/orders", early, 409);
        for (var item : Map.of("CHECK", 1, "LAB", 5, "TREAT", 9).entrySet()) {
            String worker = role(item.getKey());
            String line = order(doc, path, item.getKey(), item.getValue());
            expect(doc, "POST", path + "/diagnosis", Map.of("revision", 2), 409);
            expect(worker, "POST", line, Map.of("action", "report", "text", "未支付"), 409);
            charge(reg, line, "CASH");
            expect(doc, "POST", path + "/diagnosis", Map.of("revision", 2), 409);
            String other = role(item.getKey().equals("LAB") ? "CHECK" : "LAB");
            expect(other, "POST", line, Map.of("action", "report", "text", "越权"), 403);
            for (var row : get(worker, "/board").get("orders"))
                assertThat(row.get("kind").asText()).isEqualTo(item.getKey());
            var result = Map.of("action", "report", "text", "模拟处理结果");
            expect(pharm, "POST", line, result, 403);
            expect(worker, "GET", path, null, 403);
            post(worker, line, result);
            expect(worker, "POST", line, result, 409);
        }
        assertThat(get(reg, path).toString()).doesNotContain("模拟处理结果", "仅医务测试");
        assertThat(get(reg, "/board").toString()).doesNotContain("模拟处理结果", "仅医务测试");
        assertThat(get(patient, path).at("/orders/0/report").asText()).isEqualTo("模拟处理结果");
        String extra = order(doc, path, "LAB", 6);
        charge(reg, extra, "ALIPAY");
        expect(doc, "POST", path + "/transition", Map.of("action", "finish"), 409);
        action(reg, extra, "refund");
        expect(reg, "POST", path + "/diagnosis", Map.of("revision", 2), 403);
        expect(doc, "POST", path + "/diagnosis", Map.of("revision", 1), 409);
        post(doc, path + "/diagnosis", Map.of("revision", 2));
        assertThat(get(doc, path).at("/note/confirmedAt").asText()).isNotEmpty();
        int quantity = get(pharm, "/board").at("/drugs/0/quantity").asInt();
        String rx = order(doc, path, "RX", 1);
        expect(pharm, "POST", rx, Map.of("action", "dispense"), 409);
        charge(patient, rx, "WECHAT");
        expect(patient, "POST", rx, Map.of("action", "refund"), 403);
        expect(reg, "POST", rx, Map.of("action", "pay"), 409);
        dispenseRx(pharm, rx);
        assertThat(get(pharm, "/board").at("/drugs/0/quantity").asInt()).isEqualTo(quantity - 2);
        expect(reg, "POST", rx, Map.of("action", "refund"), 409);
        post(pharm, rx, Map.of("action","return","text","教学退药"));
        expect(pharm, "POST", rx, Map.of("action", "return"), 409);
        assertThat(get(pharm, "/board").at("/drugs/0/quantity").asInt()).isEqualTo(quantity);

        action(doc, path + "/transition", "finish");
        JsonNode detail = get(patient, path);
        assertThat(detail.at("/visit/visitState").asText()).isEqualTo("FINISHED");
        int total = 0;
        for (var receipt : detail.path("receipts")) total += receipt.path("amount").asInt();
        assertThat(total).isEqualTo(1800 + 12800 + 2400 + 3500);
        var next = admit(patient, registration(3, today.plusDays(1)));
        String nextPath = "/visits/" + next.at("/visit/id").asLong();
        expect(doc,"GET",nextPath+"/history",null,403);
        assertThat(get(role("D003"),nextPath+"/history")).isEmpty();
        assertThat(get(role("root"), nextPath + "/history").at("/0/diagnosis").asText()).isEqualTo("演示病例二");
        expect(patient, "POST", "/payments", signup(registration(3, today.plusDays(1))), 409);
        action(patient, nextPath + "/transition", "cancel");
        expect(patient, "POST", nextPath + "/transition", Map.of("action", "cancel"), 409);
    }

    @Test
    void accessBoundariesAndPublicScreen() throws Exception {
        expect("", "GET", "/board", null, 401);
        var screen = get("", "/screen");
        assertThat(screen.isArray()).isTrue();
        assertThat(screen.toString())
                .doesNotContain("patientId", "registerId", "realName", "age", "gender", "doctorId");
        String patient = role("PATIENT");
        var board = get(patient, "/board");
        assertThat(board.toString()).doesNotContain("pinDigest", "receipts", "drugs");
        assertThat(board.get("visits").size()).isPositive();
        for (JsonNode v : board.get("visits")) assertThat(v.get("patientId").asLong()).isEqualTo(1L);
        expect(patient, "GET", "/receipts?day=" + today, null, 403);
        expect(patient, "GET", "/movements", null, 403);
        action(patient, "/logout", "logout");
        expect(patient, "GET", "/board", null, 401);
    }

    @Test
    void stockRejectionRollsBackAndPreventsDoublePosting() throws Exception {
        String pharmacy = role("PHARMACY");
        int n = get(pharmacy, "/board").at("/drugs/1/quantity").asInt();
        String requestKey = key();
        expect(pharmacy, "POST", "/stock/2",
                Map.of("requestKey", requestKey, "delta", -n - 1, "reason", "盘点"), 409);
        var accepted = Map.of("requestKey", requestKey, "delta", 8, "reason", "补货");
        post(pharmacy, "/stock/2", accepted);
        expect(pharmacy, "POST", "/stock/2", accepted, 409);
        assertThat(get(pharmacy, "/board").at("/drugs/1/quantity").asInt()).isEqualTo(n + 8);
        assertThat(get(pharmacy, "/movements").at("/0/delta").asInt()).isEqualTo(8);
    }

    @Test
    void helpUsesOnlyReviewedWorkflowTopics() throws Exception {
        String reg = role("REG");
        for (var sample :
                Map.of("怎样取药", "药房取药", "可以退费吗", "退费与退药", "如何取消挂号", "取消挂号",
                           "过号怎么办", "候诊与叫号", "我在哪看报告", "报告与医技")
                        .entrySet()) {
            var result = post(reg, "/help", Map.of("question", sample.getKey()));
            assertThat(result.get("mode").asText()).isEqualTo("本地知识库");
            assertThat(result.at("/sources/0").asText()).isEqualTo(sample.getValue());
        }
        assertThat(post(reg, "/help", Map.of("question", "请帮我诊断")).path("sources")).isEmpty();
        assertThat(post(reg, "/help", Map.of("question", "不相关的问题")).path("sources")).isEmpty();
    }

    @Test
    void helpUsesCurrentRegistrationRulesAndNoPersonalData() throws Exception {
        String p = role("PATIENT");
        for (var example : Map.of("挂号后怎么报到", "到院报到", "怎样帮家人挂号", "家人代办",
                "能改约时间吗", "改约时间", "三项可以合并缴费吗", "缴费与收款").entrySet()) {
            var reply = post(p, "/help", Map.of("question", example.getKey()));
            assertThat(reply.at("/sources/0").asText()).isEqualTo(example.getValue());
        }
        var reply = post(p, "/help", Map.of("question", "明天呼吸科还有号吗？"));
        var plan = get(p, "/appointments/week").get(1).get("doctors");
        for (var slot : reply.path("slots")) {
            assertThat(slot.has("patientId")).isFalse();
            assertThat(slot.has("remaining")).isTrue();
            assertThat(plan).contains(slot);
        }
    }

    @Test
    void directoryShowsQuotaAndNeverRegistersByItself() throws Exception {
        String patient = role("PATIENT");
        var initial = get(patient, "/board").path("visits").size();
        var resp = post(patient, "/help", Map.of("question", "明天呼吸内科还有号吗？"));
        assertThat(resp.path("day").asText()).isEqualTo(today.plusDays(1).toString());
        assertThat(resp.path("slots")).hasSize(2);
        assertThat(resp.path("mode").asText()).isEqualTo("实时号源");
        var loc = post(patient, "/help", Map.of("question", "药房怎么走？"));
        assertThat(loc.path("destination").asText()).isEqualTo("门诊药房");
        var unknown = post(patient, "/help", Map.of("question", "明天骨科还有号吗"));
        assertThat(unknown.path("slots")).isEmpty();
        var report = post(patient, "/help", Map.of("question", "在哪里看检查报告？"));
        assertThat(report.at("/sources/0").asText()).isEqualTo("报告与医技");
        var invalid = post(patient, "/help", Map.of("question", "2月30日儿科有号吗"));
        assertThat(invalid.path("slots")).isEmpty();
        assertThat(get(patient, "/board").path("visits").size()).isEqualTo(initial);
    }

    @Test
    void validateDatesNumbersAndPrivileges() throws Exception {
        String reg = role("REG");
        expect(reg, "GET", "/board?day=not-a-date", null, 400);
        expect(reg, "POST", "/payments", signup(
                Map.of("doctorId", 1, "day", today, "gender", "男", "age", 23.7, "realName", "单元测试",
                        "requestKey", key())),
                400);
        expect(reg, "POST", "/payments", signup(
                Map.of("doctorId", 1, "day", today, "gender", "男", "realName", "单元测试", "requestKey",
                        key())),
                409);
        expect(reg, "POST", "/payments", signup(registration(2, today.plusDays(7))), 409);
        expect(reg, "POST", "/payments", signup(registration(2, today.minusDays(1))), 409);
        expect(reg, "PUT", "/schedule", Map.of("id", 1, "day", today, "quota", 150), 403);
        expect(reg, "POST", "/stock/1", Map.of("delta", 1, "reason", "模拟入库", "requestKey", key()), 403);
    }

    @Test
    void lastSlotIsAtomicAndCancellationReleasesIt() throws Exception {
        String admin = role("ADMIN"), reg = role("REG");
        LocalDate d = today.plusDays(5);
        var slot = Map.of("id", 5, "day", d, "quota", 1);
        expect(reg, "PUT", "/schedule", slot, 403);
        expect(admin, "PUT", "/schedule", slot, 200);
        var gate = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(5);
        var results = new ArrayList<Future<MvcResult>>();
        try {
            for (int i = 0; i < 5; i++) {
                String url = checkout(reg, signup(registration(5, d))) + "/simulate";
                results.add(workers.submit(() -> {
                    gate.await();
                    return run(reg, "POST", url, Map.of("result", "SUCCESS"));
                }));
            }
            gate.countDown();
            int wins = 0;
            long id = 0;
            for (var pending : results) {
                var response = pending.get(20, TimeUnit.SECONDS).getResponse();
                assertThat(response.getStatus()).isEqualTo(200);
                var trade = json.readTree(response.getContentAsByteArray()).at("/list/trade");
                assertThat(trade.path("payState").asText()).isIn("SUCCESS", "FAILED");
                if (trade.path("payState").asText().equals("SUCCESS")) {
                    wins++;
                    id = trade.path("registerId").asLong();
                }
            }
            assertThat(wins).isOne();
            assertThat(get(reg, "/doctors?day=" + d).at("/4/booked").asInt()).isOne();
            action(reg, "/visits/" + id + "/transition", "cancel");
            assertThat(get(reg, "/doctors?day=" + d).at("/4/booked").asInt()).isZero();
        } finally {
            workers.shutdownNow();
        }
    }
}

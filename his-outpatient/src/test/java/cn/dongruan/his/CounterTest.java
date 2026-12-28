package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CounterTest extends ClinicSupport {
    @Test
    @org.springframework.transaction.annotation.Transactional
    void locationChangesFollowOpenVisitsOnly() throws Exception {
        String manager = role("M001"), reg = role("REG"), doctor = role("DOCTOR");
        var active = admit(reg, registration(2, today));
        String p = loginPatient(active), path = "/visits/" + active.at("/visit/id").asLong();
        var cancelled = admit(reg, registration(2, today.plusDays(1)));
        String c = loginPatient(cancelled);
        String old = "/visits/" + cancelled.at("/visit/id").asLong();
        action(reg, old + "/transition", "cancel");
        var clinician =
                (com.fasterxml.jackson.databind.node.ObjectNode) get(manager, "/admin/directory").at("/doctors/1");
        clinician.put("room", "5F · 506");
        expect(manager, "PUT", "/admin/doctor", clinician, 200);
        assertThat(get(p, "/board").get("messages").toString()).contains("诊室变更", "5F · 506");
        assertThat(get(c, "/board").get("messages").toString()).doesNotContain("诊室变更", "5F · 506");
        var location = post(p, "/help", Map.of("question", clinician.get("name").asText() + "在哪个诊室？"));
        assertThat(location.get("answer").asText()).contains("5F · 506");

        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("complaint", "模拟", "revision", 0), 200);
        String lab = order(doctor, path, "LAB", 5);
        charge(p, lab, "ALIPAY");
        var tech = (com.fasterxml.jackson.databind.node.ObjectNode) get(manager, "/board").at("/services/4");
        tech.put("destination", "东区 · 新检验窗口");
        expect(manager, "PUT", "/admin/service", tech, 200);
        assertThat(get(p, "/board").get("messages").toString()).contains("执行地点变更", "东区 · 新检验窗口");
        var place = post(p, "/help", Map.of("question", tech.get("name").asText() + "在哪里？"));
        assertThat(place.get("destination").asText()).isEqualTo("东区 · 新检验窗口");
        post(role("LAB"), lab, Map.of("action", "report", "text", "模拟完成"));
        tech.put("destination", "东区 · 其他窗口");
        expect(manager, "PUT", "/admin/service", tech, 200);
        assertThat(get(p, "/board").get("messages").toString()).doesNotContain("东区 · 其他窗口");
    }

    @Test
    void onlyAdminCanTrackAndProjectionOmitsPersonalClinicalAndPaymentIdentifiers() throws Exception {
        String reg = role("REG"), doctor = role("DOCTOR"), root = role("root");
        var ticket = admit(reg, registration(2, today));
        String visit = "/visits/" + ticket.at("/visit/id").asLong();
        String trace = visit + "/tracking";
        for (String name : new String[] {"REG", "DOCTOR", "CHECK", "LAB", "TREAT", "PHARMACY"})
            expect(role(name), "GET", trace, null, 403);
        expect(loginPatient(ticket), "GET", trace, null, 403);
        expect("", "GET", trace, null, 401);
        expect(root, "GET", "/visits/999999999/tracking", null, 404);
        action(doctor, visit + "/transition", "start");
        expect(doctor, "PUT", visit + "/note", Map.of("complaint", "隐藏主诉", "revision", 0), 200);
        String lab = order(doctor, visit, "LAB", 5);
        var unpaid = get(root, trace);
        assertThat(unpaid.path("received").asLong()).isEqualTo(1800);
        assertThat(unpaid.path("pending").asLong()).isEqualTo(2400);
        assertThat(unpaid.at("/visit/queueNo")).isEqualTo(ticket.at("/visit/queueNo"));
        assertThat(unpaid.at("/note/revision").asInt()).isEqualTo(1);
        assertThat(unpaid.at("/orders/0/orderState").asText()).isEqualTo("UNPAID");
        charge(reg, lab, "ALIPAY");
        var paid = get(root, trace);
        assertThat(paid.path("received").asLong()).isEqualTo(4200);
        assertThat(paid.path("pending").asLong(-1)).isZero();
        assertThat(paid.at("/receipts/0/kind").asText()).isEqualTo("LAB");
        action(reg, lab, "refund");
        var refunded = get(root, trace);
        assertThat(refunded.path("received").asLong()).isEqualTo(4200);
        assertThat(refunded.path("refunded").asLong()).isEqualTo(2400);
        assertThat(refunded.at("/orders/0/orderState").asText()).isEqualTo("REFUNDED");
        assertThat(refunded.at("/receipts/0/payChannel").asText()).isEqualTo("ALIPAY");
        assertThat(refunded.toString())
                .doesNotContain("模拟苏南", "隐藏主诉", "仅医务测试", "patientId", "realName", "complaint",
                        "report", "instruction", "itemName", "tradeNo", "gatewayNo", "pin");
    }

    @Test
    void scheduleChangesAreReflectedOnTheDailyBoardWeekAndPaymentQuote() throws Exception {
        String root = role("root"), reg = role("REG");
        var d = today.plusDays(4);
        var old = get(reg, "/doctors?day=" + d).at("/1/quota").asInt();
        try {
            expect(root, "PUT", "/schedule", Map.of("id", 2, "day", d, "quota", 0), 200);
            assertThat(get(reg, "/doctors/week").at("/4/doctors/1/quota").asInt(-1)).isZero();
            assertThat(get(reg, "/board?day=" + d).at("/doctors/1/quota").asInt(-1)).isZero();
            expect(reg, "POST", "/payments", signup(registration(2, d)), 409);
        } finally {
            expect(root, "PUT", "/schedule", Map.of("id", 2, "day", d, "quota", old), 200);
        }
    }

    @Test
    void closingInstructionsAndReceiptPermissionStaySeparate() throws Exception {
        String reg = role("REG");
        var reply = post(reg, "/help", Map.of("question", "日结怎么核对现金？"));
        assertThat(reply.at("/sources/0").asText()).isEqualTo("收费日结");
        assertThat(reply.path("answer").asText()).contains("不封账");
        for (String role : new String[] {"CHECK", "LAB", "TREAT", "PHARMACY", "DOCTOR", "PATIENT"}) {
            String user = role(role);
            expect(user, "GET", "/receipts?day=" + today, null, 403);
            expect(user, "GET", "/payments?day=" + today, null, 403);
        }
    }

    @Test
    void staffCanRebookTheSameCardButCannotCreateADuplicateOrResetThePin() throws Exception {
        String reg = role("REG");
        var ticket = admit(reg, registration(3, today));
        long card = ticket.at("/visit/patientId").asLong();
        String patient = loginPatient(ticket);
        var repeat = new HashMap<>(registration(3, today.plusDays(1)));
        repeat.put("cardId", card);
        repeat.put("realName", "错误姓名");
        expect(reg, "POST", "/payments", signup(repeat), 409);
        repeat.put("realName", "模拟苏南");
        repeat.remove("age");
        repeat.remove("gender");
        var appointment = admit(reg, repeat);
        assertThat(appointment.at("/visit/patientId").asLong()).isEqualTo(card);
        assertThat(appointment.path("code").asText()).isEmpty();
        assertThat(get(patient, "/board").get("visits")).hasSize(2);
        repeat.put("requestKey", key());
        expect(reg, "POST", "/payments", signup(repeat), 409);
        repeat.put("cardId", card + 1);
        expect(patient, "POST", "/payments", signup(repeat), 403);
        assertThat(get(reg, "/doctors/week")).hasSize(7);
        assertThat(get(reg, "/doctors/week").at("/6/day").asText()).isEqualTo(today.plusDays(6).toString());
        expect(role("PHARMACY"), "GET", "/doctors/week", null, 403);
    }

    @Test
    void originalMerchantNumberFindsBothSidesOfAReversalAndTheLedgerUsesPaymentDate() throws Exception {
        String reg = role("REG");
        var ack = admit(reg, registration(4, today.plusDays(1)));
        long id = ack.at("/visit/id").asLong();
        String visit = "/visits/" + id;
        String merchant = get(reg, visit).at("/receipts/0/tradeNo").asText();
        action(reg, visit + "/transition", "cancel");
        String base = "/payments?day=" + today + "&term=" + merchant.toLowerCase(java.util.Locale.ROOT);
        assertThat(get(reg, base).path("rows")).hasSize(2);
        assertThat(get(reg, base + "&state=REFUND").at("/rows/0/originalNo").asText()).isEqualTo(merchant);
        assertThat(get(reg, base + "&channel=WECHAT&state=SUCCESS").path("rows")).hasSize(1);
        assertThat(get(reg, base + "&channel=CASH").path("rows")).isEmpty();
        expect(reg, "GET", base + "&state=NONE", null, 400);
        var receipts = get(reg, "/receipts?day=" + today);
        assertThat(receipts.at("/0/registerId").asLong()).isEqualTo(id);
        assertThat(receipts.at("/0/realName").asText()).isEqualTo("模拟苏南");
        assertThat(receipts.at("/0/itemName").asText()).isEqualTo("挂号费");
    }
}

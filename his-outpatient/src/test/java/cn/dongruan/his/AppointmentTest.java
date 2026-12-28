package cn.dongruan.his;

import java.util.*;
import java.time.*;
import com.fasterxml.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import cn.dongruan.his.common.Domain.Visit;

class AppointmentTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    @Autowired AppointmentService appointments;

    private String freshPatient() throws Exception {
        String pwd = "Testonly-" + key();
        var card = post("", "/account/register",
                Map.of("idNumber", testIdentity(27, "女"), "name", "预约测试", "age", 27, "gender", "女", "password", pwd, "confirmed", true));
        return post("", "/login", Map.of("account", card.get("card").asText(), "password", pwd))
                .get("token")
                .asText();
    }
    private Map<String, Object> draft(int id, LocalDate day, String slot) {
        var body = new HashMap<>(registration(id, day));
        body.put("slot", slot);
        return body;
    }
    private String path(JsonNode ticket) {
        return "/visits/" + ticket.at("/visit/id").asLong();
    }

    @Test
    void paymentIsNotArrivalAndOtherIdentitiesCannotCheckIn() throws Exception {
        String p = freshPatient(), other = freshPatient(), doc = role("D008"), reg = role("REG");
        var ticket = admit(p, draft(8, today, "WALK_IN"));
        String appt = "/appointments/" + ticket.at("/visit/id").asLong() + "/check-in";
        assertThat(ticket.at("/visit/visitState").asText()).isEqualTo("BOOKED");
        assertThat(ticket.at("/visit/arrivalStatus").asText()).isEqualTo("OPEN");
        int number = ticket.at("/visit/queueNo").asInt();
        for (var c : get("", "/screen")) assertThat(c.get("queueNo").asInt()).isNotEqualTo(number);
        expect(doc, "POST", path(ticket) + "/transition", Map.of("action", "call"), 409);
        expect(doc, "POST", path(ticket) + "/transition", Map.of("action", "start"), 409);
        var ack = Map.of("revision", 1);
        expect(other, "POST", appt, ack, 403);
        expect(doc, "POST", appt, ack, 403);
        expect(p, "POST", appt, Map.of("revision", 9), 409);
        var next = admit(reg, draft(8, today, "WALK_IN"));
        assertThat(next.at("/visit/visitState").asText()).isEqualTo("WAITING");
        var checked = post(p, appt, ack);
        assertThat(checked.get("visitState").asText()).isEqualTo("WAITING");
        assertThat(checked.get("ahead").asInt()).isPositive();
        assertThat(checked.get("queueRank").asInt()).isGreaterThan(next.at("/visit/queueRank").asInt());
        expect(reg, "POST", appt, ack, 409);
        action(doc, path(next) + "/transition", "call");
        action(doc, path(next) + "/transition", "skip");
        assertThat(get(p, path(ticket)).at("/visit/ahead").asInt()).isLessThan(checked.get("ahead").asInt());
        action(reg, path(next) + "/transition", "cancel");
        action(p, path(ticket) + "/transition", "cancel");
    }

    @Test
    void changeTimeAtomicallyPreservesVisitAndOriginalReceipt() throws Exception {
        String p = freshPatient(), other = freshPatient(), reg = role("REG");
        var original = admit(p, draft(1, today.plusDays(2), "08:00"));
        long id = original.at("/visit/id").asLong();
        String edit = "/appointments/" + id + "/reschedule";
        var future = Map.of("day", today.plusDays(4), "slot", "14:00", "revision", 1);
        expect(p, "POST", "/appointments/" + id + "/check-in", Map.of("revision", 1), 409);
        expect(other, "GET", "/appointments/week?move=" + id, null, 403);
        expect(other, "PUT", edit, future, 403);
        expect(reg, "PUT", edit, Map.of("day", today.plusDays(4), "slot", "12:40", "revision", 1), 409);
        assertThat(get(p, path(original)).at("/visit/slotCode").asText()).isEqualTo("08:00");
        expect(p, "PUT", edit, Map.of("day", today.plusDays(3), "slot", "14:00", "revision", 1), 409);
        assertThat(get(p, path(original)).at("/visit/visitDay").asText())
                .isEqualTo(today.plusDays(2).toString());
        expect(p, "PUT", edit, future, 200);
        expect(reg, "PUT", edit, future, 409);
        expect(p, "POST", path(original) + "/transition", Map.of("action", "cancel", "revision", 1), 409);
        var result = get(p, path(original));
        assertThat(result.at("/visit/visitDay").asText()).isEqualTo(today.plusDays(4).toString());
        assertThat(result.at("/visit/slotCode").asText()).isEqualTo("14:00");
        assertThat(result.get("receipts")).hasSize(1);
        assertThat(result.get("events").toString()).contains("改约");
        action(p, path(original) + "/transition", "cancel");
        assertThat(get(p, path(original)).get("receipts")).hasSize(2);
    }

    @Test
    void lowQuotaAndPendingAppointmentHaveUnambiguousPublicAndPrivateViews() throws Exception {
        String patient = freshPatient(), other = freshPatient(), root = role("ROOT");
        LocalDate day = today.plusDays(5);
        int initial = get(root, "/doctors?day=" + day).at("/5/quota").asInt();
        Map<String, Object> quota = new HashMap<>(Map.of("id", 6, "day", day, "quota", 4));
        try {
            expect(root, "PUT", "/schedule", quota, 200);
            var slots = get("", "/appointments/week").at("/5/doctors/5/slots");
            assertThat(slots.at("/0/offered").asBoolean()).isTrue();
            assertThat(slots.at("/8/offered").booleanValue()).isFalse();
            assertThat(slots.at("/8/remaining").asInt()).isZero();
            expect(patient, "POST", "/payments", signup(draft(6, day, "13:30")), 409);
            String url = checkout(patient, signup(draft(6, day, "08:00")));
            var resumed = get(patient, url);
            assertThat(resumed.at("/bookingTime/day").asText()).isEqualTo(day.toString());
            assertThat(resumed.at("/bookingTime/slot").asText()).isEqualTo("08:00");
            assertThat(resumed.get("bookingTime").size()).isEqualTo(2);
            expect(other, "GET", url, null, 404);
            var scan = post("", "/simulator/inspect", Map.of("token", resumed.get("scanKey").asText()));
            assertThat(scan.toString())
                    .doesNotContain("bookingTime", "realName", "cardId", "slot", "patientId");
            var result = pay(patient, url);
            assertThat(result.get("bookingTime").isNull()).isTrue();
            var sold = get("", "/appointments/week").at("/5/doctors/5/slots/0");
            assertThat(sold.path("offered").asBoolean()).isTrue();
            assertThat(sold.path("remaining").asInt()).isZero();
            action(patient, "/visits/" + result.at("/trade/registerId").asLong() + "/transition", "cancel");
        } finally {
            quota.put("quota", initial);
            expect(root, "PUT", "/schedule", quota, 200);
        }
    }

    @Test
    void splitQuotaProtectsPaidVisitsAndRechecksOpenPayments() throws Exception {
        String manager = role("M001"), reg = role("REG");
        LocalDate day = today.plusDays(3);
        var old = get(manager, "/doctors?day=" + day).at("/7");
        int initial = old.path("quota").asInt();
        var split = Map.of("id", 8, "day", day, "quota", 4, "morningQuota", 0, "previousRevision",
                old.path("scheduleRevision").asInt());
        try {
            String open = checkout(reg, signup(draft(8, day, "08:00")));
            expect(manager, "PUT", "/schedule", split, 200);
            expect(manager, "PUT", "/schedule", split, 409);
            expect(reg, "PUT", "/schedule", split, 403);
            var plan = get("", "/appointments/week").at("/3/doctors/7");
            assertThat(plan.get("remaining").asInt()).isEqualTo(4);
            assertThat(plan.at("/slots/0/offered").asBoolean()).isFalse();
            assertThat(plan.at("/slots/8/remaining").asInt()).isOne();
            assertThat(
                    post(reg, open + "/simulate", Map.of("result", "SUCCESS")).at("/trade/payState").asText())
                    .isEqualTo("FAILED");
            expect(reg, "POST", "/payments", signup(draft(8, day, "08:00")), 409);
            var paid = admit(reg, draft(8, day, "13:30"));
            var amOnly = Map.of("id", 8, "day", day, "quota", 4, "morningQuota", 4);
            expect(manager, "PUT", "/schedule", amOnly, 409);
            action(reg, path(paid) + "/transition", "cancel");
            expect(manager, "PUT", "/schedule", amOnly, 200);
            assertThat(get("", "/appointments/week").at("/3/doctors/7/slots/8/offered").asBoolean()).isFalse();
        } finally {
            expect(manager, "PUT", "/schedule", Map.of("id", 8, "day", day, "quota", initial), 200);
        }
    }

    @Test
    void splitShiftCannotOverbookViaTheWalkInChannel() throws Exception {
        String admin = role("M001"), reg = role("REG");
        var original = get(admin, "/doctors?day=" + today).at("/7");
        boolean morning = LocalTime.now().getHour() < 12;
        int am = original.path("morningBooked").asInt();
        int pm = original.path("booked").asInt() - am;
        int initial = original.path("quota").asInt();
        String cancel = null;
        try {
            int total = am + pm + 1;
            expect(admin, "PUT", "/schedule",
                    Map.of("id", 8, "day", today, "quota", total, "morningQuota", am + (morning ? 0 : 1)),
                    200);
            expect(reg, "POST", "/payments", signup(draft(8, today, "WALK_IN")), 409);
            expect(admin, "PUT", "/schedule",
                    Map.of("id", 8, "day", today, "quota", total, "morningQuota", am + (morning ? 1 : 0)),
                    200);
            var plan = get(reg, "/board").at("/doctors/7");
            assertThat(plan.path("remaining").asInt()).isOne();
            var paid = admit(reg, draft(8, today, "WALK_IN"));
            cancel = path(paid) + "/transition";
            var after = get(reg, "/doctors/week").at("/0/doctors/7");
            assertThat(after.path("remaining").asInt()).isZero();
            assertThat(after.path("morningBooked").asInt()).isEqualTo(am + (morning ? 1 : 0));
            expect(reg, "POST", "/payments", signup(draft(8, today, "WALK_IN")), 409);
        } finally {
            if (cancel != null)
                action(reg, cancel, "cancel");
            expect(admin, "PUT", "/schedule", Map.of("id", 8, "day", today, "quota", initial), 200);
        }
    }

    @Test
    void slotCannotBeOversoldEvenWithTwoOpenCheckoutPages() throws Exception {
        String reg = role("REG"), root = role("ROOT");
        LocalDate d = today.plusDays(6);
        var initial = get(reg, "/doctors?day=" + d).at("/6/quota").asInt();
        try {
            expect(root, "PUT", "/schedule", Map.of("id", 7, "day", d, "quota", 16), 200);
            String a = checkout(reg, signup(draft(7, d, "09:30")));
            String b = checkout(reg, signup(draft(7, d, "09:30")));
            String path = "/visits/" + pay(reg, a).at("/trade/registerId").asLong();
            assertThat(post(reg, b + "/simulate", Map.of("result", "SUCCESS")).at("/trade/payState").asText())
                    .isEqualTo("FAILED");
            expect(reg, "POST", "/payments", signup(draft(7, d, "09:30")), 409);
            action(reg, path + "/transition", "cancel");
            assertThat(get("", "/appointments/week").at("/6/doctors/6/slots/3/remaining").asInt()).isOne();
        } finally {
            expect(root, "PUT", "/schedule", Map.of("id", 7, "day", d, "quota", initial), 200);
        }
    }

    @Test
    void appointmentPrivacyTimeRulesAndNoShow() throws Exception {
        JsonNode publicWeek = get("", "/appointments/week");
        assertThat(publicWeek).hasSize(7);
        assertThat(publicWeek.toString())
                .doesNotContain("patient", "realName", "staffNo", "booked", "income", "queueNo");
        String p = freshPatient();
        var wrong = draft(4, today, "WALK_IN");
        wrong.put("expectedFee", 1);
        expect(p, "POST", "/payments", signup(wrong), 409);
        expect(p, "POST", "/payments", signup(draft(4, today.plusDays(1), "WALK_IN")), 409);
        var t = admit(p, draft(4, today, "WALK_IN"));
        long id = t.at("/visit/id").asLong();
        db.update("UPDATE register SET visit_day=?,queue_no=99999 WHERE id=?", today.minusDays(1), id);
        appointments.closeUnreported();
        assertThat(get(p, path(t)).at("/visit/visitState").asText()).isEqualTo("NO_SHOW");
        expect(p, "POST", path(t) + "/transition", Map.of("action", "cancel"), 409);
        action(role("REG"), path(t) + "/transition", "cancel");
        var v = new Visit();
        v.visitDay = today;
        v.slotCode = "14:00";
        v.visitState = "BOOKED";
        assertThat(AppointmentService.arrival(v, today.atTime(13, 29))).isEqualTo("EARLY");
        assertThat(AppointmentService.arrival(v, today.atTime(13, 30))).isEqualTo("OPEN");
        assertThat(AppointmentService.arrival(v, today.atTime(15, 0))).isEqualTo("LATE");
    }
}

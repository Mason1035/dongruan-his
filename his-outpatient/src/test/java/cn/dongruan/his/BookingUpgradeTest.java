package cn.dongruan.his;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class BookingUpgradeTest extends ClinicSupport {
    @Autowired JdbcTemplate db;

    private String patient() throws Exception {
        String pwd = "Booking-" + key();
        var card = post("", "/account/register", Map.of("idNumber", testIdentity(32, "男"), "name", "模拟就诊人", "age", 32, "gender", "男",
                "password", pwd, "confirmed", true));
        return post("", "/login", Map.of("account", card.path("card").asText(), "password", pwd))
                .path("token").asText();
    }

    private Map<String, Object> slot(int doctor, LocalDate day, String code) {
        var r = new HashMap<>(registration(doctor, day));
        r.put("slot", code);
        return r;
    }

    private Map<String, Object> move(int doctor, LocalDate day, String slot, int rev, int fee) {
        return Map.of("doctorId", doctor, "day", day, "slot", slot, "revision", rev, "expectedFee", fee);
    }

    private int balance(long id) {
        return db.queryForObject("select coalesce(sum(amount),0) from expense_records where register_id=? "
                + "and order_id=0 and pay_state='SUCCESS'", Integer.class, id);
    }

    @Test
    void sameDepartmentTransferSettlesOnlyDifferenceAndCancellationReturnsEveryCent() throws Exception {
        String p = patient(), stranger = patient(), manager = role("M001");
        LocalDate day = today.plusDays(2);
        long id = admit(p, slot(1, day, "08:30")).at("/visit/id").asLong();
        String edit = "/appointments/" + id + "/reschedule";
        var toPeer = move(7, day, "08:30", 1, 1800);
        expect(stranger, "PUT", edit, toPeer, 403);
        expect(manager, "PUT", edit, toPeer, 403);
        expect(p, "PUT", edit, move(2, day, "08:30", 1, 1800), 409);
        expect(p, "PUT", edit, move(7, day, "08:30", 1, 100), 409);
        var first = expect(p, "PUT", edit, toPeer, 200);
        assertThat(first.path("doctorId").asInt()).isEqualTo(7);
        assertThat(first.path("registrationFee").asInt()).isEqualTo(1800);
        assertThat(balance(id)).isEqualTo(1800);
        expect(p, "PUT", edit, toPeer, 409);
        var back = move(1, day, "09:00", 2, 2500);
        expect(p, "PUT", edit, back, 409);
        var topup = new HashMap<String,Object>(Map.of("channel","ALIPAY","requestKey", key(),
                "registerId", id, "exchange", back));
        expect(stranger, "POST", "/payments", topup, 403);
        var declined = checkout(p, topup);
        assertThat(post(p, declined+"/simulate", Map.of("result","FAILED")).at("/trade/payState").asText())
                .isEqualTo("FAILED");
        assertThat(balance(id)).isEqualTo(1800);
        assertThat(get(p, "/visits/"+id).at("/visit/doctorId").asInt()).isEqualTo(7);
        topup.put("requestKey", key());
        String firstTry = checkout(p, topup);
        topup.put("requestKey", key());
        String stale = checkout(p, topup);
        assertThat(pay(p, firstTry).at("/trade/amount").asInt()).isEqualTo(700);
        pay(p, firstTry);
        assertThat(post(p, stale+"/simulate", Map.of("result","SUCCESS")).at("/trade/payState").asText())
                .isEqualTo("FAILED");
        assertThat(balance(id)).isEqualTo(2500);
        assertThat(get(p, "/visits/"+id).at("/visit/doctorId").asInt()).isEqualTo(1);
        action(p, "/visits/"+id+"/transition", "cancel");
        assertThat(balance(id)).isZero();
        assertThat(get(p, "/visits/"+id).path("receipts")).hasSize(5);
    }

    @Test
    void suspensionBlocksPendingMoneyAndNotifiesPaidPatientUntilRebookedOrRefunded() throws Exception {
        String manager = role("M001"), p = patient(), other = patient(), cashier = role("REG");
        LocalDate day = today.plusDays(2);
        long id = admit(p, slot(2, day,"09:00")).at("/visit/id").asLong();
        var pending = checkout(other, signup(slot(2,day,"08:00")));
        var off = Map.of("doctorId",2,"day",day,"reason","教学临时调整","substituteId",8,
                "suspended",true,"revision",0);
        var path = "/appointments/closure";
        expect(cashier,"PUT",path,off,403);
        expect(p,"PUT",path,off,403);
        var result = expect(manager, "PUT", path, off, 200);
        try {
            assertThat(result.path("affected").asInt()).isPositive();
            expect(manager, "PUT", path, off, 409);
            var plan = get("", "/appointments/week").at("/2/doctors/1");
            assertThat(plan.path("suspended").asBoolean()).isTrue();
            assertThat(plan.path("remaining").asInt()).isZero();
            assertThat(plan.toString()).doesNotContain("教学临时调整");
            assertThat(get(p, "/visits/" + id).at("/visit/arrivalStatus").asText()).isEqualTo("SUSPENDED");
            assertThat(get(p, "/board").path("messages").toString()).contains("停诊");
            assertThat(post(other, pending+"/simulate", Map.of("result","SUCCESS")).at("/trade/payState")
                    .asText()).isEqualTo("FAILED");
            expect(other, "POST", "/payments", signup(slot(2,day,"08:00")), 409);
            action(p,"/visits/"+id+"/transition","cancel");
            assertThat(balance(id)).isZero();
        } finally {
            expect(manager,"PUT",path,Map.of("doctorId",2,"day",day,"suspended",false,
                    "revision",result.path("revision").asInt()),200);
        }
    }

    @Test
    void waitlistProtectsLastSlotAcrossPatientsExpiryAndPayment() throws Exception {
        String holder = patient(), first = patient(), next = patient(), reg = role("REG");
        LocalDate day = today.plusDays(6);
        // Verify the fixture before the race.
        assertThat(get("","/appointments/week").at("/6/doctors/5/slots/0/remaining").asInt()).isOne();
        var join = Map.of("doctorId",6,"day",day,"slot","08:00");
        String q = "/appointments/waitlist";
        expect(first,"POST",q,join,409);
        long ticket = admit(holder, slot(6,day,"08:00")).at("/visit/id").asLong();
        expect(reg,"POST",q,join,403);
        long one = post(first,q,join).get("id").asLong();
        expect(first,"POST",q,join,409);
        var two = post(next,q,join);
        assertThat(two.path("ahead").asInt()).isOne();
        expect(next,"DELETE",q+"/"+one,null,403);
        action(holder,"/visits/"+ticket+"/transition","cancel");
        assertThat(get(first,q).at("/0/state").asText()).isEqualTo("OFFERED");
        assertThat(get(next,q).at("/0/state").asText()).isEqualTo("WAITING");
        assertThat(get("","/appointments/week").at("/6/doctors/5/slots/0/remaining").asInt()).isZero();
        expect(reg, "POST", "/payments", signup(slot(6,day,"08:00")), 409);
        var draft = slot(6,day,"08:00");
        draft.put("waitId",one);
        expect(next, "POST","/payments",signup(draft),403);
        db.update("UPDATE booking_wait SET expires_at=? WHERE id=?", LocalDateTime.now().plusSeconds(75),one);
        var pending = checkout(first, signup(draft));
        assertThat(get(first,pending).path("remainingSeconds").asLong()).isBetween(1L,76L);
        db.update("UPDATE booking_wait SET expires_at=? WHERE id=?", LocalDateTime.now().minusSeconds(1),one);
        assertThat(post(first,pending+"/simulate", Map.of("result","SUCCESS")).at("/trade/payState").asText())
                .isEqualTo("FAILED");
        assertThat(get(next,q).at("/0/state").asText()).isEqualTo("OFFERED");
        draft = slot(6,day,"08:00");
        draft.put("waitId",two.get("id").asLong());
        long booked = admit(next,draft).at("/visit/id").asLong();
        assertThat(get(next,q).toString()).doesNotContain("OFFERED");
        action(next,"/visits/"+booked+"/transition","cancel");
    }

    @Autowired AppointmentService appointments;

    @Test
    void suspensionReleasesTheQueueAndAutomaticallyRefundsAfterDayEndOnce() throws Exception {
        String p = patient(), manager = role("M001");
        int doctor = 7;
        var id = admit(p,slot(doctor,today,"WALK_IN")).at("/visit/id").asLong();
        var checkIn = "/appointments/"+id+"/check-in";
        post(p, checkIn, Map.of("revision",1));
        var off = Map.of("doctorId",doctor,"day",today,"reason","临时会议",
                "substituteId",1,"suspended",true,"revision",0);
        String path = "/appointments/closure";
        var change = expect(manager,"PUT",path,off,200);
        try {
            var visit = get(p,"/visits/"+id).path("visit");
            assertThat(visit.get("visitState").asText()).isEqualTo("BOOKED");
            assertThat(visit.get("arrivalStatus").asText()).isEqualTo("SUSPENDED");
            expect(p,"POST",checkIn,Map.of("revision",visit.get("bookingRevision").asInt()),409);
            // Move just this synthetic visit into the past, preserving other appointments in this test context.
            LocalDate past = today.minusDays(50);
            db.update("UPDATE register SET visit_day=? WHERE id=?",past,id);
            db.update("INSERT INTO clinic_closure SELECT doctor_id,?,suspended,substitute_id,reason,revision,updated_at FROM clinic_closure WHERE doctor_id=? AND visit_day=?",past,doctor,today);
            appointments.closeUnreported();
            appointments.closeUnreported();
            assertThat(get(p,"/visits/"+id).at("/visit/visitState").asText()).isEqualTo("CANCELLED");
            assertThat(balance(id)).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM expense_records WHERE register_id=? AND amount<0",
                    Long.class,id)).isEqualTo(1L);
        } finally {
            expect(manager,"PUT",path,Map.of("doctorId",doctor,"day",today,
                    "revision",change.at("/revision").asInt(),"suspended",false),200);
        }
    }
}

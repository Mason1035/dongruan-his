package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

class OperationsReportTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    final LocalDate day = today.minusYears(10);
    final String path = "/admin/operations?day=" + day;
    final String board = "/admin/operations/board?day=" + day;

    @Test
    void managerAndAdministratorOnlyAndNoRatesWithoutDenominators() throws Exception {
        expect("", "GET", path, null, 401);
        expect("", "GET", board, null, 401);
        for (var identity : new String[] {"PHARMACY", "REG", "DOCTOR", "PATIENT"}) {
            String staff = role(identity);
            expect(staff, "GET", path, null, 403);
            expect(staff, "GET", board, null, 403);
        }
        String manager = role("M001");
        expect(manager, "GET", "/admin/operations?day=2025-02-30", null, 400);
        expect(manager, "GET", "/admin/operations", null, 400);
        var result = get(manager, path);
        assertThat(result).hasSize(1);
        var report = result.get(0);
        assertThat(report).isEqualTo(get(role("ADMIN"), path).get(0));
        assertThat(report.path("day").asText()).isEqualTo(day.toString());
        for (String field : new String[] {"arrivalRate", "noShowRate", "avgWaitMinutes"})
            assertThat(report.path(field).isNull()).as(field).isTrue();
        assertThat(report.path("departments")).isEmpty();
        assertThat(report.path("drugs")).isEmpty();
        assertThat(report.path("hourly")).hasSize(24);
        assertThat(get(manager, "/admin/operations?day=" + today).at("/0/arrived").asInt()).isPositive();
        var empty = get(manager, board);
        assertThat(empty.isObject()).isTrue();
        assertThat(empty.path("periodStart").asText()).isEqualTo(day.minusDays(6).toString());
        assertThat(empty.path("periodEnd").asText()).isEqualTo(day.toString());
        for (String field : new String[] {"dailyTrend", "departments", "doctors", "drugs", "refundAnomalies"})
            assertThat(empty.path(field).isArray() && empty.path(field).isEmpty()).as(field).isTrue();
        for (String field : new String[] {"avgMinutes", "p90Minutes", "medianMinutes", "maxMinutes"})
            assertThat(empty.at("/waitTime/" + field).isNull()).as(field).isTrue();
        assertThat(empty.at("/summary/visitDeltaPct").isNull()).isTrue();
        assertThat(empty.at("/summary/revenueDeltaPct").isNull()).isTrue();
        assertThat(get(role("ADMIN"), "/admin/operations/board?day=" + today).path("dailyTrend")).hasSize(7);
    }

    void visit(int ticket, int doctor, String state, LocalDateTime checkIn, LocalDateTime start, boolean legacy) {
        var signed = legacy ? checkIn : day.minusDays(1).atTime(12, 0);
        db.update("""
            INSERT INTO register(patient_id,doctor_id,visit_day,queue_no,visit_state,arrived_at,started_at,updated_at)
            VALUES(1,?,?,?,?,?,?,?)
            """, doctor, day, ticket, state, signed, start, signed);
        if (!legacy)
            db.update("""
                INSERT INTO visit_booking(register_id,slot_code,channel_name,checked_in_at,registration_fee)
                SELECT id,'09:00','REG',?,1000 FROM register WHERE visit_day=? AND queue_no=?
                """, checkIn, day, ticket);
    }

    void charge(String no, String original, int amount, String state, LocalDateTime when) {
        db.update("""
            INSERT INTO expense_records(register_id,order_id,amount,method,actor,trade_no,original_no,pay_state,
              pay_channel,created_at) VALUES(1,0,?,'模拟渠道','就诊卡 9983',?,?,?,'CASH',?)
            """, amount, no, original, state, when);
    }

    @Test
    @Transactional
    void appointmentCheckInSettlementCompensationsAndActualDispensesUseIndependentClocks() throws Exception {
        var at = day.atTime(8, 58);
        visit(1, 1, "FINISHED", at, at.plusMinutes(4), false);
        visit(2, 1, "IN_VISIT", at.plusMinutes(1), at.plusMinutes(3), true);
        visit(3, 7, "WAITING", at, null, false);
        visit(4, 2, "CALLED", at, null, false);
        visit(5, 2, "NO_SHOW", null, null, false);
        visit(6, 2, "CANCELLED", at, null, false);
        visit(7, 7, "EXPIRED", at, null, false);
        visit(8, 1, "BOOKED", null, null, false);
        charge("PREV-CHARGE", null, 3000, "SUCCESS", day.atStartOfDay().minusSeconds(1));
        charge("CROSS-REFUND", "PREV-CHARGE", -3000, "SUCCESS", day.atStartOfDay());
        charge("PAY", null, 2500, "SUCCESS", at);
        charge("REDUCED", null, -500, "SUCCESS", at);
        db.update("INSERT INTO registration_credit(refund_no,source_no) VALUES('REDUCED','PAY')");
        charge("BAD-REFUND", "ORPHAN", -200, "SUCCESS", at);
        charge("PAY2", null, 1000, "SUCCESS", at);
        charge("WRONG", "PAY2", -200, "SUCCESS", at);
        for (String state : new String[] {"CANCELLED", "PENDING", "FAILED", "EXPIRED"})
            charge("TRY-" + state, null, 90000, state, at);
        charge("NEXT-CHARGE", null, 9999, "SUCCESS", day.plusDays(1).atStartOfDay());
        db.update("""
            INSERT INTO drug_transaction(drug_id,order_id,delta,reason,actor,created_at) VALUES
              (1,1,-5,'处方发药','存档',?),(1,2,2,'退药入库','存档',?),(1,NULL,-400,'盘亏','存档',?),
              (2,3,-6,'处方发药','存档',?),(1,4,-1,'处方发药','存档',?)
            """, at, at, at, at, at.minusDays(1));
        db.update("INSERT INTO audit_event(register_id,actor,activity,created_at) VALUES(1,'就诊卡 9983','模拟隐私',?)", at);
        db.update("INSERT INTO identity_event(actor,action_name,happened_at) VALUES('未认证','登录失败',?)", at);
        JsonNode report = get(role("M001"), path).get(0);
        assertThat(report.toString()).doesNotContain("就诊卡", "模拟隐私", "PAY2", "patientId", "registerId",
                "realName", "tradeNo", "actor", "activity");
        assertThat(report.path("visits").asLong()).isEqualTo(7);
        assertThat(report.path("arrived").asLong()).isEqualTo(5);
        assertThat(report.path("noShows").asLong()).isOne();
        assertThat(report.path("arrivalRate").asDouble()).isEqualTo(71.43);
        assertThat(report.path("noShowRate").asDouble()).isEqualTo(14.29);
        assertThat(report.path("avgWaitMinutes").asDouble()).isEqualTo(3);
        assertThat(report.path("waitSamples").asLong()).isEqualTo(2);
        for (String field : new String[] {"booked", "inVisit", "completed", "cancelled"})
            assertThat(report.path(field).asLong()).as(field).isOne();
        assertThat(report.path("waiting").asLong()).isEqualTo(2);
        assertThat(report.at("/departments/0/visits").asLong()).isEqualTo(5);
        assertThat(report.at("/doctors/0/started").asLong()).isEqualTo(2);
        assertThat(report.at("/doctors/1/avgWaitMinutes").isNull()).isTrue();
        assertThat(report.at("/hourly/8/arrived").asLong()).isEqualTo(5);
        assertThat(report.at("/hourly/9/started").asLong()).isEqualTo(2);
        assertThat(report.path("grossFen").asLong()).isEqualTo(3500);
        assertThat(report.path("refundFen").asLong()).isEqualTo(3900);
        assertThat(report.path("netFen").asLong()).isEqualTo(-400);
        assertThat(report.at("/hourly/0/netFen").asLong()).isEqualTo(-3000);
        assertThat(report.at("/hourly/8/netFen").asLong()).isEqualTo(2600);
        assertThat(report.at("/exceptions/refunds").asLong()).isEqualTo(4);
        assertThat(report.at("/exceptions/unmatchedRefunds").asLong()).isEqualTo(2);
        for (String field : new String[] {"pending", "failed", "expired", "cancelled"})
            assertThat(report.at("/exceptions/" + field).asLong()).as(field).isOne();
        assertThat(report.at("/drugs/0/consumed").asLong()).isEqualTo(6);
        assertThat(report.at("/drugs/1/consumed").asLong()).isEqualTo(3);
        assertThat(report.at("/drugs/1/returned").asLong()).isEqualTo(2);
        for (String field : new String[] {"business", "identity", "failedLogins"})
            assertThat(report.at("/audit/" + field).asLong()).as(field).isOne();
    }

    @Test
    @Transactional
    void sevenDaysIncludeRealWaitDistributionValuedStockAndOnlyEvidenceBackedRefundAlerts() throws Exception {
        var at = day.atTime(8, 0);
        visit(1, 1, "FINISHED", at, at.plusMinutes(2), false);
        visit(2, 1, "FINISHED", at, at.plusMinutes(15), true);
        visit(3, 2, "FINISHED", at, at.plusMinutes(30), true);
        visit(4, 7, "IN_VISIT", at, at.plusMinutes(60), false);
        visit(5, 2, "NO_SHOW", null, null, false);
        visit(6, 2, "CANCELLED", at, null, false);
        db.update("""
            INSERT INTO register(patient_id,doctor_id,visit_day,queue_no,visit_state,arrived_at,started_at,updated_at)
            VALUES(1,1,?,1,'FINISHED',?,?,?)
            """, day.minusDays(7), at.minusDays(7), at.minusDays(7), at.minusDays(7));
        // The training catalog has long-dated stock. Produce this alert only in the rolled-back fixture.
        db.update("UPDATE drug_batch SET expires_on=? WHERE drug_id=3", today.plusDays(8));
        db.update("UPDATE drug_inventory SET expiration_date=? WHERE drug_id=3", today.plusDays(8));
        String marker = key();
        db.update("""
            INSERT INTO care_order(register_id,kind,item_id,item_name,quantity,unit_price,instruction,order_state,created_at,updated_at)
            VALUES(1,'RX',3,'模拟处方',4,999,?,'DONE',?,?)
            """, marker, at, at);
        long order = db.queryForObject("SELECT id FROM care_order WHERE instruction=?", Long.class, marker);
        db.update("""
            INSERT INTO drug_transaction(drug_id,order_id,delta,reason,actor,created_at) VALUES
              (3,?,-4,'处方发药','教学操作',?),(3,NULL,45,'采购入库','教学操作',?),
              (3,?,2,'退药入库','教学操作',?)
            """, order, at.minusDays(2), at, order, at);
        charge("BEFORE", null, 1000, "SUCCESS", at.minusDays(7));
        charge("FIRST", null, 3000, "SUCCESS", day.minusDays(6).atStartOfDay());
        charge("DIFF-A", null, -200, "SUCCESS", at.minusDays(1));
        charge("DIFF-B", null, -800, "SUCCESS", at);
        charge("DIFF-C", null, -50, "SUCCESS", at);
        for (String suffix : new String[] {"A","B","C"})
            db.update("INSERT INTO registration_credit(refund_no,source_no) VALUES(?,'BEFORE')", "DIFF-" + suffix);
        charge("MISSING", "UNKNOWN", -350, "SUCCESS", at);
        charge("REFUSED", null, 100000, "FAILED", at);
        charge("LATER", null, 100000, "SUCCESS", day.plusDays(1).atStartOfDay());
        var report = get(role("M001"), board);
        assertThat(report.at("/summary/totalVisits").asLong()).isEqualTo(5);
        assertThat(report.at("/summary/scheduledVisits").asLong()).isEqualTo(5);
        assertThat(report.at("/summary/arrivedVisits").asLong()).isEqualTo(4);
        assertThat(report.at("/summary/noShowVisits").asLong()).isOne();
        assertThat(report.at("/summary/cancelledVisits").asLong()).isOne();
        assertThat(report.at("/summary/grossRevenueFen").asLong()).isEqualTo(3000);
        assertThat(report.at("/summary/netRevenueFen").asLong()).isEqualTo(1600);
        assertThat(report.at("/summary/totalTransactions").asLong()).isEqualTo(5);
        assertThat(report.at("/summary/revenueDeltaPct").asDouble()).isEqualTo(60);
        assertThat(report.at("/summary/visitDeltaPct").asDouble()).isEqualTo(400);
        assertThat(report.at("/refunds/refundCount").asLong()).isEqualTo(4);
        assertThat(report.at("/refunds/refundTotalFen").asLong()).isEqualTo(1400);
        assertThat(report.at("/refunds/anomalyCount").asLong()).isEqualTo(2);
        assertThat(report.at("/refunds/anomalyTotalFen").asLong()).isEqualTo(400);
        assertThat(report.path("refundAnomalies").toString()).contains("DUPLICATE_REFUND", "OTHER");
        assertThat(report.at("/waitTime/avgMinutes").asDouble()).isEqualTo(26.75);
        assertThat(report.at("/waitTime/p90Minutes").asDouble()).isEqualTo(60);
        assertThat(report.at("/waitTime/medianMinutes").asDouble()).isEqualTo(22.5);
        assertThat(report.at("/waitTime/maxMinutes").asDouble()).isEqualTo(60);
        assertThat(report.at("/waitTime/buckets")).hasSize(4);
        for (var bucket : report.at("/waitTime/buckets"))
            assertThat(bucket.path("count").asLong()).isOne();
        assertThat(report.path("dailyTrend")).hasSize(7);
        assertThat(report.at("/dailyTrend/0/netRevenueFen").asLong()).isEqualTo(3000);
        assertThat(report.at("/dailyTrend/6/netRevenueFen").asLong()).isEqualTo(-1200);
        assertThat(report.at("/dailyTrend/0/avgWaitMinutes").isNull()).isTrue();
        assertThat(report.at("/departments/0/visits").asLong()).isEqualTo(3);
        assertThat(report.at("/departments/0/avgWaitMinutes").asDouble()).isEqualTo(25.67);
        assertThat(report.at("/doctors/0/finishedVisits").asLong()).isEqualTo(2);
        assertThat(report.at("/drugs/0/netAmountFen").asLong()).isEqualTo(1998);
        assertThat(report.at("/drugs/0/netQty").asLong()).isEqualTo(2);
        assertThat(report.at("/drugs/0/stockAlert").asText()).isEqualTo("EXPIRING_SOON");
        assertThat(report.toString()).doesNotContain(marker, "教学操作", "DIFF-A", "BEFORE", "MISSING",
                "模拟处方", "就诊卡", "patientId", "registerId", "tradeNo", "realName");
    }
}

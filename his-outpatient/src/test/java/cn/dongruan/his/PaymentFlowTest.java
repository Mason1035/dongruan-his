package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PaymentFlowTest extends ClinicSupport {
    @Autowired JdbcTemplate sql;
    @Autowired PaymentService payments;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void concurrentMaintenanceCannotDiscardUncommittedCheckout() throws Exception {
        String reg = role("REG");
        String path = checkout(reg, signup(registration(2, today.plusDays(1))));
        pay(reg, path);
        // A different database connection cannot see this transaction's newly issued session yet.
        CompletableFuture.runAsync(payments::expire).get(8, TimeUnit.SECONDS);
        var proof = post(reg, path + "/ticket", Map.of());
        assertThat(proof.path("code").asText()).hasSize(8);
    }

    @Test
    void aScanHasNoMedicalDataAndOneReceiptAcrossConcurrentCallbacks() throws Exception {
        String reg = role("REG");
        var request = signup(registration(2, today));
        var newTrade = post(reg, "/payments", request);
        String no = newTrade.at("/trade/tradeNo").asText();
        String url = "/payments/" + no;
        String qr = newTrade.path("scanKey").asText();
        assertThat(newTrade.at("/trade/payState").asText()).isEqualTo("PENDING");
        assertThat(newTrade.at("/trade/amount").asInt()).isEqualTo(1800);
        assertThat(checkout(reg, request)).isEqualTo(url);
        expect(role("REG"), "GET", url, null, 404);
        expect(reg, "POST", url + "/ticket", Map.of(), 409);
        var diff = new HashMap<>(request);
        diff.put("channel", "ALIPAY");
        expect(reg, "POST", "/payments", diff, 409);
        expect("", "POST", "/simulator/inspect", Map.of("token", qr + "x"), 404);
        var read = post("", "/simulator/inspect", Map.of("token", qr));
        assertThat(read.size()).isEqualTo(5);
        assertThat(read.toString()).doesNotContain("模拟苏南", "林敬文", "patientId", no, "actor", "registerId");
        var results = new ArrayList<Future<Integer>>();
        var pool = Executors.newFixedThreadPool(4);
        var start = new CountDownLatch(1);
        try {
            for (int i = 0; i < 4; i++) {
                boolean mobile = i % 2 == 0;
                results.add(pool.submit(() -> {
                    start.await();
                    var body = Map.of("result", "SUCCESS", "token", qr, "amount", 1, "gatewayNo", "ignored");
                    var response = run(mobile ? "" : reg, "POST",
                            mobile ? "/simulator/submit" : url + "/simulate", body).getResponse();
                    return response.getStatus();
                }));
            }
            start.countDown();
            for (var result : results) assertThat(result.get(12, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        var state = get(reg, url).get("trade");
        assertThat(state.get("payState").asText()).isEqualTo("SUCCESS");
        assertThat(state.get("gatewayNo").asText()).startsWith("SIM");
        var ticket = post(reg, url + "/ticket", Map.of());
        assertThat(post(reg, url + "/ticket", Map.of()).path("code").asText()).isEmpty();
        String patient = loginPatient(ticket);
        String path = "/visits/" + state.get("registerId").asLong();
        assertThat(get(patient, path).get("receipts")).hasSize(1);
        assertThat(get(patient, path).at("/receipts/0/amount").asInt()).isEqualTo(1800);
        assertThat(post(reg, url + "/cancel", Map.of()).at("/trade/payState").asText()).isEqualTo("SUCCESS");
        action(reg, path + "/transition", "cancel");
        var receipts = get(reg, path).get("receipts");
        assertThat(receipts).hasSize(2);
        assertThat(receipts.at("/0/originalNo").asText()).isEqualTo(no);
        assertThat(receipts.at("/0/amount").asInt()).isEqualTo(-1800);
        assertThat(receipts.at("/0/payChannel").asText()).isEqualTo("WECHAT");
        assertThat(get(reg, "/payments?day=" + today).get("rows").toString()).doesNotContain(qr, "模拟苏南");
    }

    @Test
    void unfinishedRegistrationsNeverOccupySlotsOrCountAsRevenue() throws Exception {
        String reg = role("REG");
        String appt = "/doctors?day=" + today.plusDays(2);
        int booked = get(reg, appt).at("/0/booked").asInt();
        int ledger = get(reg, "/receipts?day=" + today).size();
        for (String state : List.of("FAILED", "CANCELLED", "EXPIRED")) {
            String url = checkout(reg, signup(registration(1, today.plusDays(2))));
            String no = url.substring("/payments/".length());
            assertThat(get(reg, appt).at("/0/booked").asInt()).isEqualTo(booked);
            if (state.equals("FAILED")) post(reg, url + "/simulate", Map.of("result", state));
            if (state.equals("CANCELLED")) post(reg, url + "/cancel", Map.of());
            if (state.equals("EXPIRED"))
                sql.update("UPDATE expense_records SET expires_at=? WHERE trade_no=?", LocalDateTime.now().minusMinutes(1), no);
            var duplicate = post(reg, url + "/simulate", Map.of("result", "SUCCESS"));
            assertThat(duplicate.at("/trade/payState").asText()).isEqualTo(state);
            assertThat(get(reg, appt).at("/0/booked").asInt()).isEqualTo(booked);
            assertThat(get(reg, "/receipts?day=" + today)).hasSize(ledger);
        }
        expect(role("DOCTOR"), "POST", "/payments", signup(registration(1,today)), 403);
        expect(role("PATIENT"), "POST", "/payments", Map.of("requestKey", key(),
                "channel", "CASH", "registration", registration(1,today)), 403);
        expect(role("LAB"), "GET", "/payments?day=" + today, null, 403);
        expect(reg, "GET", "/payments?day=" + today + "&page=0", null, 400);
    }

    @Test
    void changingDeskInvalidatesTheLinkAndReleasesTheCharge() throws Exception {
        String doctor = role("DOCTOR"), reg = role("REG");
        var ticket = admit(reg, registration(2, today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("complaint", "模拟检查", "revision", 0), 200);
        String line = order(doctor, path, "CHECK", 2);
        var attempt = post(reg, "/payments", bill(line, "ALIPAY"));
        String scan = attempt.get("scanKey").asText();
        post(reg, "/logout", Map.of());
        expect("", "POST", "/simulator/submit", Map.of("token", scan, "result", "SUCCESS"), 404);
        assertThat(sql.queryForObject("SELECT pay_state FROM expense_records WHERE trade_no=?", String.class,
                attempt.at("/trade/tradeNo").asText())).isEqualTo("CANCELLED");
        String nextCashier = role("REG");
        charge(nextCashier, line, "CASH");
        assertThat(get(nextCashier, path).get("receipts")).hasSize(2);
        assertThat(get(doctor,path).get("receipts")).isEmpty();
    }

    @Test
    void failedPaymentCanRetryButCancelledOrVoidedBillsCannotBeRevived() throws Exception {
        String root = role("root");
        var ticket = admit(root, registration(3,today));
        String patient = loginPatient(ticket);
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(root, path + "/transition", "start");
        expect(root,"PUT",path+"/note",Map.of("complaint","演示复诊","revision",0),200);
        String line = order(root, path, "LAB", 5);
        expect(role("PATIENT"), "POST", "/payments", bill(line, "ALIPAY"), 403);
        String first = checkout(patient,bill(line, "ALIPAY"));
        expect(root, "POST", "/payments", bill(line, "CASH"), 409);
        expect(patient, "POST", first + "/simulate", Map.of("result","OTHER"), 400);
        post(patient, first + "/simulate", Map.of("result","FAILED"));
        assertThat(get(patient,path).at("/orders/0/orderState").asText()).isEqualTo("UNPAID");
        assertThat(get(patient,path).get("receipts")).hasSize(1);
        String second = checkout(root, bill(line,"CASH"));
        assertThat(get(root,second).path("scanKey").isNull()).isTrue();
        pay(root, second);
        assertThat(get(patient,path).at("/orders/0/orderState").asText()).isEqualTo("PAID");
        action(root, line, "refund");
        assertThat(get(patient,path).at("/receipts/0/originalNo").asText()).isEqualTo(second.substring(10));
        String line2 = order(root, path, "CHECK", 2);
        String cancelled = checkout(patient, bill(line2,"WECHAT"));
        action(root, line2,"void");
        var late = post(patient,cancelled + "/simulate", Map.of("result","SUCCESS"));
        assertThat(late.at("/trade/payState").asText()).isEqualTo("CANCELLED");
        assertThat(get(patient,path).get("receipts")).hasSize(3);
    }
}

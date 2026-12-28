package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SupplyFlowTest extends ClinicSupport {
    static final String SUPPLIERS = "/stock/suppliers", PURCHASES = "/stock/purchases";
    @Autowired JdbcTemplate db;

    String code() {
        return "DC" + key().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    Map<String, Object> supplierForm(String code, int revision, boolean enabled) {
        return Map.of("code", code, "name", "教学供货 " + code, "contact", "教学联系",
                "phone", "000-00000", "enabled", enabled, "revision", revision, "requestKey", key());
    }

    int drug(String pharm, int quantity) throws Exception {
        String code = code();
        return post(pharm, "/drugs", Map.of("code", code, "name", "模拟库存 " + code, "spec", "教学规格",
                "unit", "盒", "priceFen", 1234, "thresholdQty", 1, "quantity", quantity,
                "expirationDate", today.plusMonths(6), "requestKey", key())).asInt();
    }

    Map<String, Object> line(int id, String code, int quantity, LocalDate expiry) {
        return Map.of("drugId", id, "batchCode", code, "expiresOn", expiry,
                "quantity", quantity, "unitCostFen", 501);
    }

    Map<String, Object> order(long supplier, String delivery, List<?> lines) {
        return Map.of("supplierId", supplier, "deliveryNo", delivery, "lines", lines, "requestKey", key());
    }

    Map<String, Object> count(JsonNode batch, int actual) {
        return Map.of("batchId", batch.get("id"), "countedQty", actual, "bookQty", batch.get("quantity"),
                "lastMovementId", batch.get("lastMovementId"), "reason", "教学核对", "requestKey", key());
    }

    JsonNode filtered(String actor, String delivery) throws Exception {
        return get(actor, PURCHASES + "?q=" + delivery).at("/rows/0");
    }

    void approve(long id) throws Exception {
        String manager = role("M001");
        post(manager, "/stock/approvals/" + id, Map.of("requestKey", key(), "decision", "APPROVED", "reason", "复核测试"));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void firstInboundRequiresAnIdentifiedBatchAndBalancedStock() throws Exception {
        String ph = role("PHARMACY");
        int manual=drug(ph,0), purchasing=drug(ph,0), inconsistent=drug(ph,0);
        for (int id: new int[]{manual,purchasing,inconsistent})
            db.update("DELETE FROM drug_batch WHERE drug_id=?",id);
        db.update("UPDATE drug_inventory SET quantity=1 WHERE drug_id=?",inconsistent);
        String route="/stock/"+manual;
        assertThat(get(ph,route+"/batches")).isEmpty();
        expect(ph,"GET","/stock/"+inconsistent+"/batches",null,409);
        var incoming=Map.of("requestKey",key(),"delta",3,"batchCode","FRESH","expirationDate",today.plusYears(1),"reason","初始入库");
        post(ph,route,incoming);
        assertThat(get(ph,route+"/batches").at("/0/quantity").asInt()).isEqualTo(3);
        long supplier=post(ph,SUPPLIERS,supplierForm(code(),0,true)).asLong();
        long id=post(ph,PURCHASES,order(supplier,code(),List.of(line(purchasing,code(),3,today.plusYears(1))))).asLong();
        approve(id);
        post(ph,PURCHASES+"/"+id+"/receive",Map.of("requestKey",key()));
        assertThat(get(ph,"/stock/"+purchasing+"/batches").at("/0/quantity").asInt()).isEqualTo(3);
        var change=new HashMap<String,Object>(incoming);
        change.put("requestKey",key());
        expect(ph,"POST","/stock/"+inconsistent,change,409);
        expect(ph,"POST",PURCHASES,order(supplier,code(),List.of(line(inconsistent,code(),2,today.plusYears(1)))),409);
    }

    @Test
    void approvalIsIndependentAndCantBypassReceiptOrRejectTwice() throws Exception {
        String ph = role("PHARMACY"), m = role("M001"), root = role("ADMIN");
        String delivery = code();
        long supplier = post(ph, SUPPLIERS, supplierForm(code(), 0, true)).asLong();
        int id = drug(ph, 1);
        long po = post(ph, PURCHASES, order(supplier, delivery, List.of(line(id,code(),2,today)))).asLong();
        String list = "/stock/approvals?q=" + delivery, dec = "/stock/approvals/" + po;
        String receive = PURCHASES + "/" + po + "/receive";
        expect(ph, "GET", list, null, 403);
        expect(role("REG"), "GET", list, null, 403);
        assertThat(get(m,list).at("/rows/0/id").asLong()).isEqualTo(po);
        var decline = Map.of("requestKey",key(),"decision","DECLINED","reason","规格有误");
        expect(ph, "POST", receive, Map.of("requestKey",key()),409);
        expect(ph, "POST", dec, decline,403);
        expect(m, "POST", dec, Map.of("requestKey",key(),"decision","APPROVED"),400);
        post(m, dec, decline);
        assertThat(get(m,list + "&state=DECLINED").at("/rows/0/approvalReason").asText()).isEqualTo("规格有误");
        assertThat(filtered(ph,delivery).path("state").asText()).isEqualTo("CANCELLED");
        expect(m,"POST",dec,Map.of("requestKey",key(),"decision","APPROVED","reason","重复审批"),409);
        expect(ph, "POST", receive, Map.of("requestKey",key()),409);
        long own = post(root, PURCHASES, order(supplier, code(), List.of(line(id,code(),2,today)))).asLong();
        expect(root,"POST","/stock/approvals/"+own,Map.of("requestKey",key(),"decision","APPROVED","reason","自审"),409);
        conserved(id,1);
    }

    String paid(String reg, String doctor, int id) throws Exception {
        String path = "/visits/" + admit(reg, registration(2, today)).at("/visit/id").asLong();
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("complaint", "教学病历", "diagnosis", "模拟诊断", "revision", 0), 200);
        post(doctor, path + "/diagnosis", Map.of("revision", 1));
        String rx = order(doctor, path, "RX", id);
        charge(reg, rx, "CASH");
        return rx;
    }

    void conserved(int drugId, int expected) {
        assertThat(db.queryForObject("SELECT quantity FROM drug_inventory WHERE drug_id=?", Integer.class, drugId))
                .isEqualTo(expected);
        for (String sql : List.of("SELECT SUM(quantity) FROM drug_batch WHERE drug_id=?",
                "SELECT SUM(delta) FROM drug_transaction WHERE drug_id=?",
                "SELECT SUM(e.delta) FROM drug_batch_entry e JOIN drug_batch b ON e.batch_id=b.id WHERE b.drug_id=?"))
            assertThat(db.queryForObject(sql, Integer.class, drugId)).as(sql).isEqualTo(expected);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM drug_batch b WHERE b.drug_id=? AND b.quantity!=
            (SELECT COALESCE(SUM(e.delta),0) FROM drug_batch_entry e WHERE e.batch_id=b.id)
            """, Integer.class, drugId)).isZero();
    }

    @Test
    void supplierRevisionDisabledStateCancellationAndStaffIsolation() throws Exception {
        String pharm = role("PHARMACY"), manager = role("M001"), admin = role("ADMIN"), doc = role("DOCTOR");
        String name = code(), delivery = code();
        var form = supplierForm(name, 0, true);
        for (String path : List.of(SUPPLIERS, PURCHASES, "/stock/expiry", "/stock/counts", "/movements")) {
            expect("", "GET", path, null, 401);
            expect(manager, "GET", path, null, 403);
            expect(doc, "GET", path, null, 403);
        }
        expect(role("PATIENT"), "POST", SUPPLIERS, form, 403);
        long supplier = post(admin, SUPPLIERS, form).asLong();
        expect(pharm, "POST", SUPPLIERS, form, 409);
        expect(pharm, "POST", SUPPLIERS, supplierForm(name, 0, true), 409);
        int id = drug(pharm, 1);
        var draft = order(supplier, delivery, List.of(line(id, code(), 5, today)));
        expect(manager, "POST", PURCHASES, draft, 403);
        long purchase = post(pharm, PURCHASES, draft).asLong();
        String order = PURCHASES + "/" + purchase, supplierPath = SUPPLIERS + "/" + supplier;
        expect(doc, "POST", order + "/receive", Map.of("requestKey", key()), 403);
        expect(manager, "POST", order + "/cancel", Map.of("requestKey", key(), "reason", "越界"), 403);
        expect(doc, "POST", "/stock/" + id + "/count", Map.of(), 403);
        expect(doc, "PUT", supplierPath, supplierForm(name, 1, false), 403);
        expect(pharm, "PUT", supplierPath, supplierForm(code(), 1, true), 409);
        expect(pharm, "PUT", supplierPath, supplierForm(name, 1, false), 200);
        expect(pharm, "PUT", supplierPath, supplierForm(name, 1, true), 409);
        expect(pharm, "POST", PURCHASES, order(supplier, code(), List.of(line(id, code(), 5, today))), 409);
        expect(pharm, "POST", order + "/receive", Map.of("requestKey", key()), 409);
        expect(pharm, "POST", order + "/cancel", Map.of("requestKey", key()), 400);
        post(pharm, order + "/cancel", Map.of("requestKey", key(), "reason", "送货取消"));
        expect(pharm, "PUT", supplierPath, supplierForm(name, 2, true), 200);
        expect(pharm, "POST", order + "/receive", Map.of("requestKey", key()), 409);
        assertThat(filtered(pharm, delivery).path("state").asText()).isEqualTo("CANCELLED");
        assertThat(filtered(pharm, delivery).path("cancelReason").asText()).isEqualTo("送货取消");
        assertThat(get(pharm, PURCHASES + "?state=PENDING&q=" + delivery).path("total").asInt()).isZero();
        expect(pharm, "GET", PURCHASES + "?state=UNKNOWN", null, 400);
        expect(pharm, "GET", PURCHASES + "?size=51", null, 400);
        expect(pharm, "GET", "/stock/counts?page=0", null, 400);
        conserved(id, 1);
    }

    @Test
    void receiptIsAtomicAndReversibleDispensingUsesEarliestValidPurchaseBatch() throws Exception {
        String pharm = role("PHARMACY"), reg = role("REG"), doc = role("DOCTOR");
        long supplier = post(pharm, SUPPLIERS, supplierForm(code(), 0, true)).asLong();
        int id = drug(pharm, 3), another = drug(pharm, 2);
        String delivery = code(), first = code(), second = code(), stock = "/stock/" + id;
        var lines = List.of(line(id, second, 2, today.plusDays(5)), line(id, first, 1, today),
                line(another, code(), 3, today.plusDays(35)));
        var body = order(supplier, delivery, lines);
        long purchase = post(pharm, PURCHASES, body).asLong();
        expect(pharm, "POST", PURCHASES, body, 409);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery.toLowerCase(Locale.ROOT), lines), 409);
        var pending = filtered(pharm, first);
        assertThat(pending.path("state").asText()).isEqualTo("PENDING");
        assertThat(pending.path("lines")).hasSize(3);
        assertThat(pending.path("totalFen").asLong()).isEqualTo(3006);
        assertThat(pending.at("/lines/0/movementId").isNull()).isTrue();
        conserved(id, 3);
        assertThat(get(pharm, stock + "/batches")).hasSize(1);
        approve(purchase);
        String receive = PURCHASES + "/" + purchase + "/receive";
        var confirmation = Map.of("requestKey", key());
        post(pharm, receive, confirmation);
        expect(pharm, "POST", receive, confirmation, 409);
        expect(pharm, "POST", receive, Map.of("requestKey", key()), 409);
        expect(pharm, "POST", PURCHASES + "/" + purchase + "/cancel", Map.of("requestKey", key(), "reason", "不能作废"), 409);
        var received = filtered(pharm, delivery);
        assertThat(received.path("state").asText()).isEqualTo("RECEIVED");
        for (JsonNode line : received.path("lines"))
            assertThat(line.path("movementId").asLong()).isPositive();
        var last = get(pharm, "/movements").get(0);
        assertThat(last.path("purchaseId").asLong()).isEqualTo(purchase);
        assertThat(last.path("deliveryNo").asText()).isEqualTo(delivery);
        assertThat(last.path("id").asLong()).isEqualTo(received.at("/lines/2/movementId").asLong());
        conserved(id, 6);
        conserved(another, 5);
        String rx = paid(reg, doc, id);
        var before = get(pharm, stock + "/batches");
        dispenseRx(pharm, rx);
        var move = get(pharm, "/movements").get(0);
        assertThat(move.at("/batches/0/code").asText()).isEqualTo(first);
        assertThat(move.at("/batches/1/code").asText()).isEqualTo(second);
        conserved(id, 4);
        post(pharm, rx, Map.of("action", "return", "text", "原批次退药"));
        conserved(id, 6);
        assertThat(get(pharm, stock + "/batches").at("/0/quantity").asInt()).isEqualTo(1);
        expect(pharm, "POST", stock + "/count", count(before.get(0), 0), 409);
    }

    @Test
    void staleCountsReservationsReconciliationAndExpiryBoundaries() throws Exception {
        String pharm = role("PHARMACY"), reg = role("REG"), doc = role("DOCTOR");
        int id = drug(pharm, 3), another = drug(pharm, 2);
        String stock = "/stock/" + id, count = stock + "/count";
        var initial = get(pharm, stock + "/batches").get(0);
        String code = db.queryForObject("SELECT drug_code FROM drug_info WHERE id=?", String.class, id);
        String history = "/stock/counts?q=" + code;
        String rx = paid(reg, doc, id);
        expect(pharm, "POST", count, count(initial, -1), 400);
        expect(pharm, "POST", count, count(initial, 1), 409);
        expect(pharm, "POST", "/stock/" + another + "/count", count(initial, 3), 409);
        var form = count(initial, 2);
        assertThat(post(pharm, count, form).asInt()).isEqualTo(-1);
        expect(pharm, "POST", count, form, 409);
        expect(pharm, "POST", count, count(initial, 4), 409);
        var row = get(pharm, history).at("/rows/0");
        assertThat(row.path("delta").asLong()).isEqualTo(-1);
        assertThat(row.path("actor").asText()).contains("P001");
        assertThat(get(pharm, "/movements").at("/0/countId").asLong()).isEqualTo(row.path("id").asLong());
        var current = get(pharm, stock + "/batches").get(0);
        assertThat(post(pharm, count, count(current, 2)).asInt()).isZero();
        assertThat(get(pharm, history).at("/rows/0/movementId").isNull()).isTrue();
        assertThat(get(pharm, history + "&changed=true").path("total").asLong()).isEqualTo(1);
        assertThat(post(pharm, count, count(current, 4)).asInt()).isEqualTo(2);
        action(reg, rx, "refund");
        db.update("UPDATE drug_batch SET expires_on=? WHERE drug_id=?", today.minusDays(1), id);
        var aged = get(pharm, stock + "/batches").get(0);
        expect(pharm, "POST", count, count(aged, 5), 409);
        String day30 = code(), day31 = code();
        for (int days : List.of(30, 31))
            post(pharm, stock, Map.of("requestKey", key(), "delta", 1, "reason", "教学补货", "batchCode",
                    days == 30 ? day30 : day31, "expirationDate", today.plusDays(days)));
        var matches = new ArrayList<Integer>();
        for (var alert : get(pharm, "/stock/expiry?days=30"))
            if (alert.path("drugId").asInt() == id)
                matches.add(alert.path("daysLeft").asInt());
        assertThat(matches).containsExactly(-1, 30);
        post(pharm, count, count(aged, 0));
        assertThat(get(pharm, "/stock/expiry?days=0").toString()).doesNotContain(code);
        expect(pharm, "GET", "/stock/expiry?days=366", null, 400);
        expect(pharm, "GET", "/stock/expiry?days=-1", null, 400);
        conserved(id, 2);
    }

    @Test
    void invalidAndConflictingLinesNeverLeavePartialStockOrLedger() throws Exception {
        String pharm = role("PHARMACY");
        long supplier = post(pharm, SUPPLIERS, supplierForm(code(), 0, true)).asLong();
        int id = drug(pharm, 3), another = drug(pharm, 2);
        String delivery = code(), batch = code(), conflict = code();
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of()), 400);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of(line(id, "", 1, today))), 400);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of(line(id, batch, 0, today))), 400);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of(line(id, batch, 1, today.minusDays(1)))), 400);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of(line(id, "INITIAL", 1, today))), 409);
        var first = line(id, batch, 5, today);
        expect(pharm, "POST", PURCHASES, order(supplier, delivery, List.of(first, first)), 409);
        long purchase = post(pharm, PURCHASES, order(supplier, delivery, List.of(first, line(another, conflict, 2, today)))).asLong();
        approve(purchase);
        post(pharm, "/stock/" + another, Map.of("delta", 1, "batchCode", conflict, "expirationDate",
                today.plusDays(3), "reason", "另一批先到", "requestKey", key()));
        expect(pharm, "POST", PURCHASES + "/" + purchase + "/receive", Map.of("requestKey", key()), 409);
        assertThat(filtered(pharm, delivery).path("state").asText()).isEqualTo("PENDING");
        assertThat(filtered(pharm, delivery).at("/lines/0/movementId").isNull()).isTrue();
        assertThat(get(pharm, "/stock/" + id + "/batches")).hasSize(1);
        assertThat(get(pharm, "/movements").toString()).doesNotContain(delivery);
        conserved(id, 3);
        conserved(another, 3);
    }

    @Test
    void twoIndependentConfirmationsOnlyPostOneReceipt() throws Exception {
        String pharm = role("PHARMACY");
        long supplier = post(pharm, SUPPLIERS, supplierForm(code(), 0, true)).asLong();
        int id = drug(pharm, 3);
        long purchase = post(pharm, PURCHASES, order(supplier, code(), List.of(line(id, code(), 7, today)))).asLong();
        approve(purchase);
        String receive = PURCHASES + "/" + purchase + "/receive";
        var workers = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        Callable<Integer> task = () -> {
            gate.await(5, TimeUnit.SECONDS);
            return run(pharm, "POST", receive, Map.of("requestKey", key())).getResponse().getStatus();
        };
        try {
            var a = workers.submit(task);
            var b = workers.submit(task);
            gate.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            workers.shutdownNow();
        }
        conserved(id, 10);
    }
}

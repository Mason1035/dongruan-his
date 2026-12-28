package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StockroomTest extends ClinicSupport {
    private Map<String, Object> draft() {
        return new HashMap<>(Map.of("code", "jy-" + key().substring(0, 8), "name", "教学样品", "spec",
                "演示规格", "unit", "盒", "priceFen", 1230, "thresholdQty", 1, "quantity", 2, "expirationDate",
                today.plusMonths(6), "requestKey", key()));
    }

    private JsonNode drug(String actor, int id) throws Exception {
        for (var row : get(actor, "/board").path("drugs"))
            if (row.path("id").asInt() == id)
                return row;
        throw new AssertionError("Missing drug " + id);
    }

    @Test
    void retiredSampleStaysInHistoryButCannotBeIssuedRestockedOrSelectedInTemplates() throws Exception {
        String pharm = role("PHARMACY"), doctor = role("DOCTOR"), manager = role("M001");
        var form = draft();
        form.put("manufacturer", "华北制药股份有限公司");
        form.put("name", "阿莫西林胶囊");
        form.put("spec", "0.25g×40粒");
        form.put("priceFen", 525);
        form.put("expirationDate", today.plusDays(15));
        int id = post(pharm, "/drugs", form).asInt();
        assertThat(drug(doctor, id).path("manufacturer").asText()).isEqualTo(form.get("manufacturer"));
        assertThat(drug(pharm, id).path("priceFen").intValue()).isEqualTo(525);
        String reg = role("REG");
        var ticket = admit(reg, registration(2, today));
        String visit = "/visits/" + ticket.at("/visit/id").asLong();
        action(doctor, visit + "/transition", "start");
        expect(doctor, "PUT", visit + "/note",
                Map.of("complaint", "模拟就诊", "diagnosis", "教学演练", "revision", 0), 200);
        post(doctor, visit + "/diagnosis", Map.of("revision", 1));
        String first = order(doctor, visit, "RX", id);
        String pending = order(doctor, visit, "RX", id);
        charge(reg, first, "CASH");
        dispenseRx(pharm, first);
        db.update("UPDATE drug_info SET drug_type=? WHERE id=?", "历史样例", id);
        post(pharm, first, Map.of("action", "return", "text", "历史模拟退药"));
        assertThat(get(reg, visit).at("/receipts/0/amount").asInt()).isEqualTo(-1050);
        expect(reg, "POST", "/payments", bill(pending, "CASH"), 409);
        expect(doctor, "POST", visit + "/orders",
                Map.of("kind", "RX", "itemId", id, "quantity", 1, "requestKey", key(),
                        "usage", Map.of("route","教学途径","dose","仅供演练","frequency","模拟","days",2),
                        "reviewed", true, "duplicateReviewed", true, "noteRevision", 2), 409);
        for (var row : get(doctor, "/board").path("drugs")) assertThat(row.path("id").asInt()).isNotEqualTo(id);
        for (var row : get(manager, "/admin/template-drugs")) assertThat(row.path("id").asInt()).isNotEqualTo(id);
        for (var row : get(pharm, "/stock/expiry?days=30")) assertThat(row.path("drugId").asInt()).isNotEqualTo(id);
        expect(pharm, "POST", "/stock/" + id, Map.of("requestKey", key(), "delta", 1, "reason", "测试"), 409);
        var move = get(pharm, "/movements").get(0);
        assertThat(move.path("drugId").asInt()).isEqualTo(id);
        assertThat(move.path("drugName").asText()).isEqualTo(form.get("name"));
        assertThat(move.path("drugUnit").asText()).isEqualTo("盒");
    }

    @Test
    void drugCatalogShowsExactFenToBothRolesAlongsideLegacyYuan() throws Exception {
        String pharmacy = role("PHARMACY"), doctor = role("DOCTOR");
        var form = draft();
        form.put("priceFen", 29);
        var id = post(pharmacy, "/drugs", form).asInt();
        for (String actor : java.util.List.of(pharmacy, doctor)) {
            var row = drug(actor, id);
            assertThat(row.path("priceFen").isIntegralNumber()).isTrue();
            assertThat(row.path("priceFen").intValue()).isEqualTo(29);
            assertThat(row.path("price").decimalValue()).isEqualByComparingTo("0.29");
        }
    }

    @Test
    void createTrackAndSetLimitsOnceWithoutOverwritingAnotherOperator() throws Exception {
        String pharm = role("PHARMACY"), doc = role("DOCTOR");
        var form = draft();
        expect(doc, "POST", "/drugs", form, 403);
        form.put("expirationDate", today.minusDays(1));
        expect(pharm, "POST", "/drugs", form, 400);
        form.put("expirationDate", today.plusDays(90));
        form.put("priceFen", 0);
        expect(pharm, "POST", "/drugs", form, 400);
        form.put("priceFen", 1230);
        int id = post(pharm, "/drugs", form).asInt();
        expect(pharm, "POST", "/drugs", form, 409);
        form.put("requestKey", key());
        expect(pharm, "POST", "/drugs", form, 409);
        var row = drug(doc, id);
        assertThat(row.path("code").asText()).startsWith("JY-");
        assertThat(row.path("price").decimalValue().toPlainString()).isIn("12.30", "12.3");
        assertThat(row.path("quantity").asInt()).isEqualTo(2);
        assertThat(get(pharm, "/movements").at("/0/reason").asText()).isEqualTo("建档入库");
        var change = Map.of("previousQty", 1, "thresholdQty", 5);
        String threshold = "/stock/" + id + "/threshold";
        expect(doc, "PUT", threshold, change, 403);
        expect(pharm, "PUT", threshold, change, 200);
        expect(pharm, "PUT", threshold, Map.of("previousQty", 1, "thresholdQty", 0), 409);
        assertThat(drug(pharm, id).path("thresholdQty").asInt()).isEqualTo(5);
    }

    @Test
    void twoCheckoutsCannotSellTheSameBoxesAndBothKindsOfReversalReleaseStock() throws Exception {
        String root = role("root"), reg = role("REG"), pharm = role("PHARMACY");
        int id = post(pharm, "/drugs", draft()).asInt();
        var ticket = admit(reg, registration(2, today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(root, path + "/transition", "start");
        expect(root, "PUT", path + "/note",
                Map.of("complaint", "演示", "diagnosis", "教学确诊", "revision", 0), 200);
        post(root, path + "/diagnosis", Map.of("revision", 1));
        String first = order(root, path, "RX", id);
        String second = order(root, path, "RX", id);
        String p1 = checkout(reg, bill(first, "CASH")), p2 = checkout(reg, bill(second, "WECHAT"));
        pay(reg, p1);
        assertThat(drug(pharm, id).path("reservedQty").asInt()).isEqualTo(2);
        var refused = post(reg, p2 + "/simulate", Map.of("result", "SUCCESS"));
        assertThat(refused.at("/trade/payState").asText()).isEqualTo("FAILED");
        assertThat(get(reg, path).path("receipts")).hasSize(2);
        expect(pharm, "POST", "/stock/" + id, Map.of("requestKey", key(), "delta", -1, "reason", "出库"), 409);
        action(reg, first, "refund");
        assertThat(drug(pharm, id).path("reservedQty").asInt()).isZero();
        charge(reg, second, "ALIPAY");
        dispenseRx(pharm, second);
        assertThat(drug(pharm, id).path("reservedQty").asInt()).isZero();
        assertThat(drug(pharm, id).path("quantity").asInt()).isZero();
        post(pharm, second, Map.of("action", "return", "text", "测试退药入库"));
        assertThat(drug(pharm, id).path("quantity").asInt()).isEqualTo(2);
        assertThat(get(reg, path).at("/receipts/0/amount").asInt()).isEqualTo(-2460);
    }
    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate db;

    @Test
    void issueEarliestUsableBatchesAndRestoreTheExactDispenseBreakdown() throws Exception {
        String doctor = role("D002"), reg = role("REG"), pharm = role("PHARMACY");
        int id = post(pharm, "/drugs", draft()).asInt();
        String stock = "/stock/" + id;
        expect(doctor, "GET", stock + "/batches", null, 403);
        post(pharm, stock,
                Map.of("requestKey", key(), "delta", 1, "batchCode", "soon", "expirationDate",
                        today.plusDays(5), "reason", "批次补货"));
        expect(pharm, "POST", stock,
                Map.of("requestKey", key(), "delta", 1, "batchCode", "SOON", "expirationDate",
                        today.plusDays(10), "reason", "批次效期不符"),
                409);
        expect(pharm, "POST", stock, Map.of("requestKey", key(), "delta", 1, "reason", "未指定批次"), 409);
        var ticket = admit(reg, registration(2, today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note",
                Map.of("complaint", "演示", "diagnosis", "教学确诊", "revision", 0), 200);
        post(doctor, path + "/diagnosis", Map.of("revision", 1));
        String rx = order(doctor, path, "RX", id);
        charge(reg, rx, "CASH");
        expect(pharm, "POST", stock,
                Map.of("requestKey", key(), "delta", -2, "batchCode", "INITIAL", "reason", "已预留"), 409);
        dispenseRx(pharm, rx);
        var lots = get(pharm, stock + "/batches");
        assertThat(lots.at("/0/code").asText()).isEqualTo("SOON");
        assertThat(lots.at("/0/quantity").asInt()).isZero();
        assertThat(lots.at("/1/quantity").asInt()).isOne();
        var movement = get(pharm, "/movements").get(0);
        assertThat(movement.path("batches")).hasSize(2);
        assertThat(movement.at("/batches/0/code").asText()).isEqualTo("SOON");
        assertThat(movement.at("/batches/1/delta").asInt()).isEqualTo(-1);
        // A newer delivery now expires earlier. It cannot receive the returned boxes.
        post(pharm, stock,
                Map.of("requestKey", key(), "delta", 4, "batchCode", "NEW", "expirationDate",
                        today.plusDays(1), "reason", "另一批"));
        post(pharm, rx, Map.of("action", "return", "text", "演示按原批次退药"));
        expect(pharm, "POST", rx, Map.of("action", "return", "text", "重复"), 409);
        lots = get(pharm, stock + "/batches");
        assertThat(lots.at("/0/quantity").asInt()).isEqualTo(4);
        assertThat(lots.at("/1/quantity").asInt()).isEqualTo(1);
        assertThat(lots.at("/2/quantity").asInt()).isEqualTo(2);
        assertThat(drug(pharm, id).path("quantity").asInt()).isEqualTo(7);
    }

    @Test
    void agingReservedGoodsCannotBeUsedAndShortagesDoNotPartiallyDeduct() throws Exception {
        String doctor = role("D002"), reg = role("REG"), pharm = role("PHARMACY");
        int id = post(pharm, "/drugs", draft()).asInt();
        String stock = "/stock/" + id;
        var ticket = admit(reg, registration(2, today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note",
                Map.of("complaint", "演示", "diagnosis", "教学确诊", "revision", 0), 200);
        post(doctor, path + "/diagnosis", Map.of("revision", 1));
        String rx = order(doctor, path, "RX", id);
        charge(reg, rx, "CASH");
        readyRx(pharm, rx);
        // Simulate arrival of a later business date in this disposable test fixture.
        db.update("UPDATE drug_batch SET expires_on=? WHERE drug_id=?", today.minusDays(1), id);
        post(pharm, stock,
                Map.of("requestKey", key(), "delta", 1, "batchCode", "FRESH", "expirationDate",
                        today.plusDays(40), "reason", "补货"));
        expect(pharm, "POST", rx, Map.of("action", "dispense"), 409);
        assertThat(get(pharm, stock + "/batches").at("/1/quantity").asInt()).isOne();
        assertThat(drug(pharm, id).path("expiredQty").asInt()).isEqualTo(2);
        expect(pharm, "POST", stock,
                Map.of("requestKey", key(), "delta", 1, "batchCode", "INITIAL", "reason", "已过期"), 409);
        post(pharm, stock, Map.of("requestKey", key(), "delta", 1, "batchCode", "FRESH", "reason", "补货"));
        action(pharm, rx, "dispense");
        assertThat(get(pharm, stock + "/batches").at("/0/quantity").asInt()).isEqualTo(2);
        assertThat(drug(pharm, id).path("quantity").asInt()).isEqualTo(2);
        post(pharm, stock, Map.of("requestKey", key(), "delta", -2, "batchCode", "INITIAL", "reason", "报损"));
        assertThat(drug(pharm, id).path("quantity").asInt()).isZero();
    }
}

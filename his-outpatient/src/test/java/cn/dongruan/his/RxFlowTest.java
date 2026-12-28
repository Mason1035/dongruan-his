package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="spring.datasource.url=jdbc:h2:mem:rxFlow4;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class RxFlowTest extends ClinicSupport {
    record Case(String patient, String doctor, String counter, String pharmacy, String path) {}

    private Case start() throws Exception {
        String reg = role("REG"), doc = role("DOCTOR");
        var ticket = admit(reg,registration(2,today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doc, path + "/transition", "start");
        expect(doc, "PUT", path + "/note", Map.of("complaint","模拟", "allergy","课堂核对信息",
                "diagnosis","教学", "revision",0),200);
        post(doc,path + "/diagnosis",Map.of("revision",1));
        return new Case(loginPatient(ticket),doc,reg,role("PHARMACY"),path);
    }

    private Map<String,Object> rx(int product) {
        return new HashMap<>(Map.of("kind","RX","itemId",product,"quantity",1,
                "usage",Map.of("route","教学","dose","教学","frequency","教学","days",1),
                "noteRevision",2,"reviewed",true,"requestKey",key()));
    }

    private JsonNode first(Case v) throws Exception {
        return get(v.patient,v.path).at("/orders/0");
    }

    private String issue(Case v, int product) throws Exception {
        post(v.doctor,v.path + "/orders",rx(product));
        return v.path + "/orders/" + first(v).path("id").asLong();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void priceReviewPreservesIssuedOrdersEvenAfterASecondAdjustment() throws Exception {
        Case v=start();
        String first=issue(v,1);
        int prior=first(v).path("unitPrice").asInt();
        var manager=role("M001");
        String listing="/admin/medicine-prices", path=listing+"/1";
        expect(v.pharmacy,"GET",listing,null,403);
        expect(v.patient,"GET",path,null,403);
        var change=Map.of("revision",0,"requestKey",key(),"oldFen",prior,"newFen",prior+3,"reason","教学调价");
        expect(v.doctor,"PUT",path,change,403);
        expect(manager,"PUT",path,change,200);
        var log=get(manager,path);
        assertThat(log.size()).isEqualTo(1);
        assertThat(log.at("/0/oldFen").asInt()).isEqualTo(prior);
        assertThat(log.at("/0/newFen").asInt()).isEqualTo(prior+3);
        int revision=log.at("/0/revision").asInt();
        assertThat(get(manager,listing).at("/0/priceFen").asInt()).isEqualTo(prior+3);
        assertThat(first(v).path("unitPrice").asInt()).isEqualTo(prior);
        charge(v.patient,first,"WECHAT");
        var same=rx(1);
        same.put("duplicateReviewed",true);
        same.put("expectedPriceFen",prior);
        expect(v.doctor,"POST",v.path+"/orders",same,409);
        same.put("expectedPriceFen",prior+3);
        same.put("requestKey",key());
        post(v.doctor,v.path+"/orders",same);
        assertThat(first(v).path("unitPrice").asInt()).isEqualTo(prior+3);
        expect(manager,"PUT",path,Map.of("revision",revision,"requestKey",key(),"oldFen",prior+3,
                     "newFen",prior,"reason","恢复教学定价"),200);
        expect(manager,"PUT",path,Map.of("revision",0,"requestKey",key(),"oldFen",prior,
                     "newFen",prior+3,"reason","旧页面"),409);
        assertThat(get(manager,path).size()).isEqualTo(2);
        assertThat(first(v).path("unitPrice").asInt()).isEqualTo(prior+3);
    }

    @Test
    void cannotIssueIncompleteUnreviewedStaleOrUnacknowledgedDuplicate() throws Exception {
        Case v = start();
        var form = rx(1);
        for (String key : List.of("usage","noteRevision","reviewed")) {
            var partial = new HashMap<>(form);
            partial.remove(key);
            expect(v.doctor,"POST",v.path + "/orders",partial,409);
        }
        var incomplete = rx(1);
        incomplete.put("usage",Map.of("route","教学","dose","模拟","days",1));
        expect(v.doctor,"POST",v.path + "/orders",incomplete,400);
        var stale = rx(1);
        stale.put("noteRevision",1);
        expect(v.doctor,"POST",v.path + "/orders",stale,409);
        assertThat(get(v.patient,v.path).path("orders")).isEmpty();
        issue(v,1);
        expect(v.doctor,"POST",v.path + "/orders",form,409);
        form.put("duplicateReviewed",true);
        post(v.doctor,v.path + "/orders",form);
        assertThat(get(v.patient,v.path).path("orders")).hasSize(2);
    }

    @Test
    void rejectedRxRequiresExplicitSameVisitReplacementAndReadyBeforeDispense() throws Exception {
        Case v = start();
        String first = issue(v,1);
        long oldId = first(v).path("id").asLong();
        charge(v.patient,first,"WECHAT");
        post(v.pharmacy,first,Map.of("action","reject","text","模拟驳回"));
        assertThat(first(v).path("rxStage").asText()).isEqualTo("REJECTED");
        expect(v.doctor,"POST",v.path + "/transition",Map.of("action","finish"),409);
        expect(v.doctor,"POST",v.path + "/orders",rx(2),409);
        var replacement = rx(2);
        replacement.put("replacesId",oldId);
        Case other = start();
        expect(other.doctor,"POST",other.path + "/orders",replacement,409);
        post(v.doctor,v.path + "/orders",replacement);
        var fresh = first(v);
        replacement.put("requestKey",key());
        expect(v.doctor,"POST",v.path + "/orders",replacement,409);
        assertThat(fresh.path("replacesId").asLong()).isEqualTo(oldId);
        var original = get(v.patient,v.path).at("/orders/1");
        assertThat(original.path("rxStage").asText()).isEqualTo("REPLACED");
        assertThat(original.path("replacedById").asLong()).isEqualTo(fresh.path("id").asLong());
        assertThat(original.at("/document/decision").asText()).isEqualTo("REJECTED");
        assertThat(get(v.counter,v.path).at("/orders/1/replacedById").isNull()).isTrue();
        String line = v.path + "/orders/" + fresh.path("id").asLong();
        charge(v.patient,line,"WECHAT");
        expect(v.patient,"GET",line + "/pharmacy",null,403);
        expect(v.doctor,"POST",line,Map.of("action","reviewRx"),403);
        for (String step : List.of("prepareRx","checkRx","dispense"))
            expect(v.pharmacy,"POST",line,Map.of("action",step),409);
        action(v.pharmacy,line,"reviewRx");
        expect(v.counter,"POST",line,Map.of("action","refund"),409);
        action(v.pharmacy,line,"prepareRx");
        assertThat(first(v).path("rxStage").asText()).isEqualTo("CHECKING");
        action(v.pharmacy,line,"checkRx");
        assertThat(first(v).path("rxStage").asText()).isEqualTo("READY");
        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CountDownLatch(1);
            Callable<Integer> confirm = () -> {
                gate.await();
                return run(v.pharmacy,"POST",line,Map.of("action","dispense")).getResponse().getStatus();
            };
            var one = pool.submit(confirm);
            var two = pool.submit(confirm);
            gate.countDown();
            assertThat(List.of(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200,409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(first(v).path("rxStage").asText()).isEqualTo("DISPENSED");
        assertThat(get(v.pharmacy,line + "/pharmacy")).hasSize(6);
        action(v.doctor,v.path + "/transition","finish");
        assertThat(get(v.patient,v.path).path("receipts")).hasSize(4);
    }

    @Test
    void explicitClosureRemainsReadableWithoutAnotherCharge() throws Exception {
        Case v = start();
        String line = issue(v,2);
        charge(v.counter,line,"CASH");
        action(v.pharmacy,line,"reviewRx");
        post(v.pharmacy,line,Map.of("action","reject","text","模拟退回"));
        var close = Map.of("action","closeRx","text","教学沟通后不再开立");
        expect(v.pharmacy,"POST",line,close,403);
        expect(v.patient,"POST",line,close,403);
        expect(v.doctor,"POST",line,Map.of("action","closeRx"),400);
        post(v.doctor,line,close);
        expect(v.doctor,"POST",line,close,409);
        assertThat(first(v).path("rxStage").asText()).isEqualTo("CLOSED");
        assertThat(first(v).path("resolution").asText()).isEqualTo(close.get("text"));
        assertThat(get(v.counter,v.path).toString()).doesNotContain(close.get("text"));
        action(v.doctor,v.path + "/transition","finish");
        assertThat(get(v.patient,v.path).path("receipts")).hasSize(3);
    }
}

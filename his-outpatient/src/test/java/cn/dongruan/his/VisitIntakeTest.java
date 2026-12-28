package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="spring.datasource.url=jdbc:h2:mem:intakeTest;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class VisitIntakeTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    private Map<String,Object> entry(JsonNode v,int revision) {
        var payload=new HashMap<String,Object>();
        payload.put("patientId",v.get("patientId").asLong());
        payload.put("doctorId",v.get("doctorId").asInt());
        payload.put("bookingRevision",v.get("bookingRevision").asInt());
        payload.put("revision",revision);
        payload.put("complaint","风铃测试：今天嗓子发痒");
        payload.put("history","昨天开始，带了旧资料");
        payload.put("allergy","需当面核实");
        return payload;
    }
    @Test
    void patientStatementIsNotTheChartAndDoesNotLeakToCashierOtherDoctorOrQueue() throws Exception {
        String reg=role("REG"),doc=role("D002");
        var ticket=admit(reg,registration(2,today));
        String owner=loginPatient(ticket),path="/visits/"+ticket.at("/visit/id").asLong();
        var v=get(owner,path).get("visit");
        var form=entry(v,0);
        assertThat(get(doc,path).path("previous")).isEmpty();
        assertThat(get(doc,path).path("intake").isNull()).isTrue();
        expect(reg,"POST",path+"/intake",form,403);
        expect(doc,"POST",path+"/intake",form,403);
        expect(role("1"),"POST",path+"/intake",form,403);
        form.put("complaint","字".repeat(501));
        expect(owner,"POST",path+"/intake",form,400);
        form=entry(v,0);
        assertThat(post(owner,path+"/intake",form).get("revision").asInt()).isEqualTo(1);
        expect(owner,"POST",path+"/intake",form,409);
        var chart=get(doc,path);
        assertThat(chart.at("/intake/complaint").asText()).contains("风铃测试");
        assertThat(chart.get("note").isNull()).isTrue();
        assertThat(chart.has("sharedHistory")).isFalse();
        assertThat(chart.path("events").toString()).doesNotContain("风铃测试");
        assertThat(get(reg,path).has("intake")).isFalse();
        assertThat(get(role("root"),path).has("intake")).isFalse();
        assertThat(get(doc,"/board").toString()).doesNotContain("风铃测试");
        assertThat(get("","/screen").toString()).doesNotContain("风铃测试");
        expect(role("D008"),"GET",path,null,403);
        action(owner,path+"/transition","cancel");
        expect(owner,"POST",path+"/intake",entry(v,1),409);
        assertThat(get(doc,path).has("intake")).isFalse();
    }
    @Test
    void onlyCardOwnerCanShareOtherPhysiciansSummariesAndWithdrawWithoutChangingNotes() throws Exception {
        String patient=role("1"),proxy=role("2");
        long id=db.queryForObject("SELECT id FROM register WHERE patient_id=1 AND visit_state='IN_VISIT'",Long.class);
        String path="/visits/"+id;
        var me=get(patient,path);
        var v=me.get("visit");
        String doc=role("D00"+v.get("doctorId").asInt());
        JsonNode first=get(doc,path);
        assertThat(first.path("previous").size()).isBetween(1,12);
        assertThat(first.at("/previous/0/reportedComplaint").asText()).isNotBlank();
        assertThat(first.at("/intake/source").asText()).isEqualTo("SAMPLE");
        assertThat(first.has("sharedHistory")).isFalse();
        var form=entry(v,first.at("/intake/revision").asInt());
        post(proxy,"/account/link",Map.of("code",post(patient,"/account/invite",Map.of()).asText()));
        String delegate=post(proxy,"/account/switch",Map.of("card",1)).path("token").asText();
        form.put("shareHistory",true);
        expect(delegate,"POST",path+"/intake",form,403);
        form.remove("shareHistory");
        var saved=post(delegate,path+"/intake",form);
        assertThat(saved.get("source").asText()).isEqualTo("FAMILY");
        form.put("revision",saved.get("revision").asInt());
        form.put("shareHistory",true);
        var allowed=post(patient,path+"/intake",form);
        var rows=get(doc,path).get("sharedHistory");
        assertThat(rows.size()).isBetween(1,12);
        for (var r:rows) {
            assertThat(r.size()).isEqualTo(5);
            assertThat(r.has("id")||r.has("orders")||r.has("history")||r.has("receipts")).isFalse();
            assertThat(r.path("doctor").asText()).isNotEqualTo(first.at("/previous/0/doctor").asText());
        }
        Long other=db.queryForObject("SELECT MAX(id) FROM register WHERE patient_id=1 AND doctor_id<>? AND visit_state='FINISHED'",Long.class,v.get("doctorId").asInt());
        expect(doc,"GET","/visits/"+other,null,403);
        form.put("revision",allowed.get("revision").asInt());
        form.put("shareHistory",false);
        post(patient,path+"/intake",form);
        var closed=get(doc,path);
        assertThat(closed.has("sharedHistory")).isFalse();
        assertThat(closed.get("note")).isEqualTo(first.get("note"));
        assertThat(closed.get("previous")).isEqualTo(first.get("previous"));
    }
    @Test
    void reschedulingInvalidatesContentAndConsentEvenForTheSamePhysician() throws Exception {
        String pass="Testonly-"+key();
        var card=post("","/account/register",Map.of("idNumber", testIdentity(27, "女"), "name","改约测试","age",27,"gender","女","password",pass,"confirmed",true));
        String owner=post("","/login",Map.of("account",card.get("card").asText(),"password",pass)).get("token").asText();
        var draft=new HashMap<>(registration(1,today.plusDays(2)));
        draft.put("slot","08:00");
        var ticket=admit(owner,draft);
        long id=ticket.at("/visit/id").asLong();
        var path="/visits/"+id;
        var form=entry(get(owner,path).get("visit"),0);
        form.put("shareHistory",true);
        post(owner,path+"/intake",form);
        assertThat(get(role("D001"),path).has("intake")).isFalse();
        expect(owner,"PUT","/appointments/"+id+"/reschedule",Map.of("day",today.plusDays(4),"slot","14:00","revision",1),200);
        var moved=get(owner,path);
        assertThat(moved.get("intake").isNull()).isTrue();
        expect(owner,"POST",path+"/intake",form,409);
        var fresh=post(owner,path+"/intake",entry(moved.get("visit"),0));
        assertThat(fresh.get("shareHistory").asBoolean()).isFalse();
        assertThat(fresh.get("revision").asInt()).isEqualTo(1);
    }
}

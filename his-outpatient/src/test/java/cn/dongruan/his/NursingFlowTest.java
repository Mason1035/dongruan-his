package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="spring.datasource.url=jdbc:h2:mem:nurseTest;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class NursingFlowTest extends ClinicSupport {
    Map<String,Object> op(long patient,int revision,String action,Object... pairs) {
        var data=new HashMap<String,Object>();
        data.put("patientId",patient);data.put("doctorId",2);data.put("action",action);data.put("revision",revision);
        for(int i=0;i<pairs.length;i+=2)data.put((String)pairs[i],pairs[i+1]);
        return data;
    }
    @Test void sameTicketAndNurseHandover() throws Exception {
        var reg=role("REG");var dr=role("D002");var another=role("D001");var nurse=role("N001");
        var ticket=admit(reg,registration(2,today));
        var patient=loginPatient(ticket);
        var id=ticket.at("/visit/id").asLong(); var pid=ticket.at("/visit/patientId").asLong();
        String v="/visits/"+id, route="/nursing/"+id;
        var board=get(nurse,"/board");
        assertThat(board.get("orders")).isEmpty();
        assertThat(board.has("carryOrders")).isFalse();
        assertThat(board.has("revenue")).isFalse();
        var room=get(dr,"/board").get("doctors").findValuesAsText("room");
        var desk=get(nurse,"/nursing");
        assertThat(desk.toString()).contains("模拟苏南").doesNotContain("receipt","diagnosis","allergy");
        expect(patient,"GET","/nursing",null,403);
        expect(nurse,"GET",v,null,403);
        final String[] actual={null};
        board.get("doctors").forEach(d->{if(d.get("id").asInt()==2)actual[0]=d.get("room").asText();});
        assertThat(room).contains(actual[0]);
        var start=op(pid,0,"observe","temperature",36.5,"systolic",120,"diastolic",75,"pulse",80,"oxygen",98,
            "concern","测试上报不对外","text",actual[0]);
        expect(reg,"POST",route,start,403);
        expect(nurse,"POST",route,op(pid+5,0,"observe","text",actual[0]),409);
        expect(nurse,"POST",route,op(pid,0,"observe","systolic",115,"text",actual[0]),409);
        post(nurse,route,start);
        expect(nurse,"POST",route,start,409);
        assertThat(get(patient,v).toString()).contains("36.5").doesNotContain("测试上报不对外");
        assertThat(get(dr,v).toString()).contains("测试上报不对外");
        expect(another,"POST",route,op(pid,1,"ack"),403);
        action(dr,v+"/transition","call");
        post(nurse,route,op(pid,0,"requeue"));
        action(dr,v+"/transition","start");
        expect(dr,"PUT",v+"/note",Map.of("complaint","教学示例","diagnosis","课堂验证","revision",0),200);
        var task=op(pid,0,"order","text","核对就诊凭证");
        post(dr,route,task);
        expect(dr,"POST",route,task,409);
        var taskId=get(dr,v).at("/nursing/tasks/0/id").asLong();
        assertThat(taskId).isPositive();
        String line=order(dr,v,"LAB",5);
        var join=op(pid,0,"join");
        expect(patient,"POST",route,join,409);
        charge(patient,line,"WECHAT");
        expect(patient,"POST",route,join,409);
        post(role("LAB"),line,Map.of("action","report","text","课堂结果"));
        var amount=get(patient,v).get("receipts");
        expect(role("PATIENT"),"POST",route,join,403);
        post(patient,route,join);
        expect(nurse,"POST",route,join,409);
        assertThat(get(patient,v).at("/visit/returnLine/state").asText()).isEqualTo("WAITING");
        expect(another,"POST",route,op(pid,1,"call"),403);
        post(dr,route,op(pid,1,"call"));
        assertThat(get("","/screen").toString()).contains("CALLED").doesNotContain("模拟苏南","patientId","registerId");
        var b=admit(reg,registration(2,today));
        var bPath="/visits/"+b.at("/visit/id").asLong()+"/transition";
        expect(dr,"POST",bPath,Map.of("action","call"),409);
        post(nurse,route,op(pid,2,"skip"));
        action(dr,bPath,"call");
        expect(dr,"POST",route,op(pid,3,"call"),409);
        action(dr,bPath,"skip");
        post(dr,route,op(pid,3,"call"));
        post(dr,route,op(pid,4,"resume"));
        expect(patient,"POST",route,join,409);
        post(dr,v+"/diagnosis",Map.of("revision",1));
        expect(dr,"POST",v+"/transition",Map.of("action","finish"),409);
        post(dr,route,op(pid,1,"ack"));
        expect(dr,"POST",v+"/transition",Map.of("action","finish"),409);
        var complete=op(pid,1,"complete","taskId",taskId,"text","已核对");
        post(nurse,route,complete);
        expect(nurse,"POST",route,complete,409);
        action(dr,v+"/transition","finish");
        assertThat(get(patient,v).get("receipts")).isEqualTo(amount);
        assertThat(get(patient,"/board").get("visits")).hasSize(1);
        expect(patient,"POST",route,join,409);
    }
}

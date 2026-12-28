package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:clinicalV4;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class ModernClinicalTest extends ClinicSupport {
    record Session(String doc, String reg, String patient, String path, long patientId) {}

    private Session enter(boolean note) throws Exception {
        String reg = role("REG"), doc = role("D004");
        var ticket = admit(reg,registration(4,today));
        String path = "/visits/" + ticket.at("/visit/id").asLong();
        action(doc,path+"/transition","start");
        if (note)
            expect(doc,"PUT",path+"/note",Map.of("complaint","教学主诉","diagnosis","模拟记录","revision",0),200);
        return new Session(doc, reg, loginPatient(ticket), path, ticket.at("/visit/patientId").asLong());
    }

    @Test
    void structuredDraftHistoryFollowupAndSignedAddendumStayScoped() throws Exception {
        Session s = enter(false);
        String patient = s.patient, doc = s.doc, other = role("D002"), root=role("root");
        String path = s.path, endpoint = "/clinical"+path;
        var fields = Map.of("pastHistory","示例既往史","familyHistory","示例家族史","diagnosisCode","j06.9");
        var draft = Map.of("complaint","教学主诉","revision",0,"details",fields);
        expect(doc,"PUT",path+"/draft",draft,200);
        assertThat(get(doc,path).at("/draft/details/familyHistory").asText()).isEqualTo("示例家族史");
        assertThat(get(patient,path).toString()).doesNotContain("示例家族史");
        expect(doc,"PUT",path+"/note?draftRevision=1",
            Map.of("complaint","教学主诉","revision",0,"details", Map.of("diagnosisCode","无效")),400);
        expect(doc,"PUT",path+"/note?draftRevision=1",draft,200);
        assertThat(get(patient,path).at("/note/details/diagnosisCode").asText()).isEqualTo("J06.9");
        expect(doc,"PUT",path+"/note",Map.of("complaint","修改主诉","diagnosis","模拟记录","revision",1),200);
        post(doc,path+"/diagnosis",Map.of("revision",2));
        var versions=get(doc,endpoint+"/versions");
        assertThat(versions.path("editions")).hasSize(3);
        assertThat(versions.at("/editions/2/complaint").asText()).isEqualTo("教学主诉");
        assertThat(versions.at("/editions/0/details/pastHistory").asText()).isEqualTo("示例既往史");
        for (var token : List.of(s.reg,patient,other))
            expect(token,"GET",endpoint+"/versions",null,403);
        var plan = Map.of("patientId",s.patientId,"revision",0,"dueDate",today.plusDays(2).toString(),
                "text","模拟随访计划");
        post(doc,endpoint+"/plans/set",plan);
        expect(doc,"POST",endpoint+"/plans/set",plan,409);
        assertThat(get(other,"/clinical/plans").toString()).doesNotContain("模拟随访计划");
        assertThat(get(patient,"/clinical/plans").at("/0/plan").asText()).isEqualTo("模拟随访计划");
        action(doc,path+"/transition","finish");
        var reply = Map.of("patientId",s.patientId,"revision",1,"text","已收到随访");
        expect(other,"POST",endpoint+"/plans/reply",reply,403);
        post(patient,endpoint+"/plans/reply",reply);
        expect(patient,"POST",endpoint+"/plans/reply",reply,409);
        post(doc,endpoint+"/plans/respond",Map.of("patientId",s.patientId,"revision",2,"text","已核对反馈"));
        assertThat(get(patient,"/clinical/plans").at("/0/response").asText()).isEqualTo("已核对反馈");
        var update = Map.of("orderId",0,"sourceRevision",3,"version",0,"reason","内容需要补充","addition","教学补记");
        expect(patient,"POST",endpoint+"/amendments", update,403);
        expect(other,"POST",endpoint+"/amendments", update,403);
        post(doc,endpoint+"/amendments",update);
        expect(doc,"POST",endpoint+"/amendments",update,409);
        assertThat(get(patient,endpoint+"/amendments")).isEmpty();
        expect(role("M001"),"GET","/clinical/amendments",null,403);
        long id = get(root,"/clinical/amendments").at("/0/id").asLong();
        String review = "/clinical/amendments/"+id+"/review";
        var approval = Map.of("approve",true,"response","审核示例");
        expect(doc,"POST",review,approval,403);
        post(root,review,approval);
        expect(root,"POST",review,approval,409);
        assertThat(get(patient,endpoint+"/amendments").toString()).contains("教学补记")
            .doesNotContain("内容需要补充","审核示例","D004");
        assertThat(get(doc,path).at("/note/complaint").asText()).isEqualTo("修改主诉");
        assertThat(get(doc,path).at("/note/revision").asInt()).isEqualTo(3);
        expect(doc,"POST",endpoint+"/amendments",update,409);
    }

    @Test
    void twoPatientsCompeteForSameRoomAndCanOnlyBookOwnPaidOrder() throws Exception {
        Session a=enter(true), b=enter(true);
        String check=role("CHECK"), other=role("D002");
        String first=order(a.doc,a.path,"CHECK",1), second=order(b.doc,b.path,"CHECK",1);
        String scheduleA="/clinical"+first+"/reserve",scheduleB="/clinical"+second+"/reserve";
        var slot=today.plusDays(1).atTime(10,0);
        var choiceA = Map.of("revision",0,"appointmentAt",slot,"device","IMG-A","deviceRevision",1,"patientId",a.patientId);
        var choiceB = Map.of("revision",0,"appointmentAt",slot.plusMinutes(5),"device","IMG-A","deviceRevision",1,"patientId",b.patientId);
        expect(a.patient,"POST",scheduleA,choiceA,409);
        charge(a.patient,first,"WECHAT");
        charge(b.patient,second,"WECHAT");
        expect(a.patient,"POST",scheduleB,choiceB,403);
        expect(other,"GET","/clinical/devices?day="+today+"&service=1",null,403);
        var executor=Executors.newFixedThreadPool(2);
        CyclicBarrier gate=new CyclicBarrier(2);
        try {
            var one=executor.submit(()->{gate.await();return run(a.patient,"POST",scheduleA,choiceA).getResponse().getStatus();});
            var two=executor.submit(()->{gate.await();return run(b.patient,"POST",scheduleB,choiceB).getResponse().getStatus();});
            assertThat(List.of(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            boolean won=one.get()==200;
            String busy="/clinical/devices?day="+slot.toLocalDate()+"&service=1";
            var grid=get(a.patient,busy);
            assertThat(grid.path("busy")).hasSize(1);
            assertThat(grid.toString()).doesNotContain("realName","patientId","orderId");
            String picked=won?first:second;
            assertThat(get(check,picked+"/workflow").path("deviceCode").asText()).isEqualTo("IMG-A");
            expect(check,"POST",picked+"/workflow",Map.of("action","examArrival","revision",1),409);
            action(a.reg,picked,"refund");
            assertThat(get(a.patient,busy).path("busy")).isEmpty();
            if (won) post(b.patient,scheduleB,choiceB);
            else post(a.patient,scheduleA,choiceA);
        } finally {executor.shutdownNow();}
    }

    @Test
    void manualNoticeRequiresTheRightDoctorAndPreservesEarlierReport() throws Exception {
        Session s=enter(true);
        String lab=role("LAB"), other=role("D002"), check=role("CHECK"), admin=role("root");
        String line=order(s.doc,s.path,"LAB",5), work=line+"/workflow";
        charge(s.reg,line,"CASH");
        post(lab,work,Map.of("action","barcode","revision",0,"sampleType","模拟全血"));
        String code=get(lab,work).path("barcode").asText();
        post(lab,work,Map.of("action","collect","barcode",code,"revision",1));
        post(lab,work,Map.of("action","rejectSample","barcode",code,"revision",2,"text","模拟标签不完整"));
        String replacement=get(lab,work).path("barcode").asText();
        assertThat(replacement).hasSize(18).isNotEqualTo(code);
        assertThat(get(s.patient,s.path).toString()).doesNotContain("模拟标签不完整");
        expect(lab,"POST",work,Map.of("action","collect","barcode",code,"revision",3),409);
        expect(s.reg,"POST",line,Map.of("action","refund"),409);
        post(lab,work,Map.of("action","collect","barcode",replacement,"revision",3));
        post(lab,work,Map.of("action","receive","barcode",replacement,"revision",4));
        post(lab,work,Map.of("action","labReport","text","示例终审报告","revision",5,
            "readings",List.of(Map.of("name","指标甲","value","3","unit","U","low","1","high","2"))));
        var order = get(s.patient,s.path).at("/orders/0");
        String trace="/clinical/specimens/"+order.get("id").asLong();
        assertThat(get(lab,trace)).hasSize(7);
        expect(check,"GET",trace,null,403);
        assertThat(get(s.doc,"/clinical"+s.path+"/versions").at("/tests/0/readings/0/name").asText()).isEqualTo("指标甲");
        String notices="/clinical"+line+"/alerts/";
        var body=Map.of("text","教学提醒测试");
        expect(check,"POST",notices+"issue",body,403);
        post(lab,notices+"issue",body);
        expect(lab,"POST",notices+"issue",body,409);
        assertThat(get(s.doc,"/clinical/alerts").toString()).contains("教学提醒测试");
        assertThat(get(other,"/clinical/alerts").toString()).doesNotContain("教学提醒测试");
        expect(other,"POST",notices+"receive",body,403);
        expect(s.doc,"POST",s.path+"/diagnosis",Map.of("revision",1),409);
        expect(s.doc,"POST",notices+"close",body,409);
        post(s.doc,notices+"receive",Map.of());
        post(s.doc,notices+"close",Map.of("text","教学交接完成"));
        expect(s.doc,"POST",notices+"close",body,409);
        post(s.doc,s.path+"/diagnosis",Map.of("revision",1));
        assertThat(get(s.patient,s.path).toString()).doesNotContain("教学提醒测试","教学交接完成");
        var proposal=Map.of("orderId",order.get("id").asLong(),"sourceRevision",1,
            "version",0,"reason","更正说明","addition","教学报告补记");
        expect(check,"POST","/clinical"+s.path+"/amendments",proposal,403);
        post(lab,"/clinical"+s.path+"/amendments",proposal);
        assertThat(get(s.patient,s.path).toString()).doesNotContain("教学报告补记");
        String approval="/clinical/amendments/"+get(admin,"/clinical/amendments").at("/0/id").asLong()+"/review";
        post(admin,approval,Map.of("approve",true,"response","已复核"));
        var detail = get(s.patient,s.path);
        assertThat(detail.at("/orders/0/report").asText()).isEqualTo("示例终审报告");
        assertThat(detail.at("/amendments/0/text").asText()).isEqualTo("教学报告补记");
    }

    @Test
    void examQueueSubmissionAndEquipmentVersionAreGuarded() throws Exception {
        Session s=enter(true);
        String c1=role("C001"),c2=role("C002"),lab=role("LAB");
        var dev=Map.of("code","LAB4","name","模拟专用设备","room","2F 教学",
                "minutes",20,"openHour",0,"closeHour",24,"enabled",true,"revision",0,"briefing","模拟提示","serviceId",1);
        expect(lab,"PUT","/clinical/devices",dev,403);
        expect(c1,"PUT","/clinical/devices",dev,200);
        var change=new HashMap<String,Object>(dev);
        change.put("revision",1);
        change.put("enabled",false);
        String line=order(s.doc,s.path,"CHECK",1), work=line+"/workflow";
        charge(s.reg,line,"CASH");
        post(c1,work,Map.of("action","scheduleNow","device","LAB4","revision",0,"deviceRevision",1));
        expect(c1,"PUT","/clinical/devices",change,409);
        post(c1,work,Map.of("action","examArrival","revision",1));
        expect(s.reg,"POST",line,Map.of("action","refund"),409);
        expect(c1,"POST",work,Map.of("action","scheduleNow","revision",2),409);
        post(c1,work,Map.of("action","examCall","revision",2));
        var progress=get(s.patient,s.path).at("/orders/0/progress");
        assertThat(progress.get("stage").asText()).isEqualTo("EXAM_CALLED");
        assertThat(progress.get("roomName").asText()).isEqualTo("2F 教学");
        post(c1,work,Map.of("action","submit","revision",3,"text","模拟报告"));
        expect(c1,"POST",work,Map.of("action","approve","revision",4),409);
        post(c2,work,Map.of("action","approve","revision",4));
        expect(c1,"PUT","/clinical/devices",change,200);
        expect(c1,"PUT","/clinical/devices",change,409);
    }
}

package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties="spring.datasource.url=jdbc:h2:mem:governance;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class GovernanceTest extends ClinicSupport {
    static final String path="/admin/governance/";
    @Test void changeRulesAndLog() throws Exception {
        String root=role("ADMIN"), mgr=role("M001");
        expect(mgr,"GET",path+"monitor",null,403);
        var snapshot=get(root,path+"monitor");
        assertThat(snapshot.get("api").path("requests").asLong()).isPositive();
        assertThat(snapshot.get("rules").size()).isGreaterThanOrEqualTo(17);
        var stop=Map.of("key","PROFILE","value",0,"revision",0,"reason","测试暂停发布");
        expect(mgr,"PUT",path+"rules",stop,403);
        expect(root,"PUT",path+"rules",stop,200);
        assertThat(get(mgr,"/board").get("restricted").toString()).contains("PROFILE");
        expect(mgr,"PUT","/admin/doctor-introduction",Map.of("doctorId",1,"revision",0,"description","测试门诊"),403);
        expect(root,"PUT",path+"rules",Map.of("key","PROFILE","value",1,"revision",7,"reason","旧版本"),409);
        expect(root,"PUT",path+"rules",Map.of("key","PROFILE","value",1,"revision",1,"reason","恢复"),200);
        expect(root,"PUT",path+"rules",Map.of("key","HOLD_MINUTES","value",31,"revision",0,"reason","超出范围"),409);
        expect(root,"PUT",path+"rules",Map.of("key","HOLD_MINUTES","value",7,"revision",0,"reason","调整时限"),200);
        assertThat(get(mgr,"/board").at("/parameters/HOLD_MINUTES").asInt()).isEqualTo(7);
        var answer=post(role("PATIENT"),"/help",Map.of("question","候补有号后能保留多久")).path("answer").asText();
        assertThat(answer).contains("最多保留 7 分钟", "倒计时").doesNotContain("保留 10 分钟");
        var logs=get(root,path+"events?category=settings&from="+today+"&to="+today);
        assertThat(logs.toString()).contains("测试暂停发布","恢复","调整时限");
    }
    @Test void announceReadAndWithdraw() throws Exception {
        var patient=role("PATIENT");var root=role("ADMIN");var nurse=role("N001");
        var form=Map.of("heading","院内说明","body","模拟公告","lastDay",today,"audience","PATIENT");
        expect(nurse,"POST","/bulletins",form,403);
        post(root,"/bulletins",form);
        assertThat(get(nurse,"/board").get("bulletins")).isEmpty();
        var entry=get(patient,"/board").at("/bulletins/0");
        assertThat(entry.path("heading").asText()).isEqualTo("院内说明");
        String route="/bulletins/"+entry.path("id").asLong();
        expect(patient,"POST",route+"/read",Map.of("patientId",2),409);
        expect(nurse,"POST",route+"/read",Map.of(),409);
        post(patient,route+"/read",Map.of("patientId",1));
        post(patient,route+"/read",Map.of("patientId",1));
        assertThat(get(root,"/bulletins/sent").at("/0/receipts").asInt()).isOne();
        assertThat(get(patient,"/board").at("/bulletins/0/read").asBoolean()).isTrue();
        post(root,route+"/withdraw",Map.of());
        assertThat(get(patient,"/board").get("bulletins")).isEmpty();
        expect(patient,"POST",route+"/read",Map.of("patientId",1),409);
    }
    @Test void recordStaffScopesAndLogout() throws Exception {
        String root=role("ADMIN");
        String password="Test-"+key();
        expect(root,"PUT","/admin/staff",Map.of("account","NTEST","name","虚构护士","role","NURSE",
            "enabled",true,"revision",0,"password",password),200);
        var changes=get(root,path+"changes?account=NTEST");
        assertThat(changes.at("/0/afterRole").asText()).isEqualTo("NURSE");
        assertThat(changes.toString()).doesNotContain(password);
        var nurse=post("","/login",Map.of("account","NTEST","password",password,"portal","workbench")).get("token").asText();
        var s=get(root,path+"logins?account=NTEST").get(0);
        assertThat(s.path("count").asInt()).isOne();
        assertThat(s.toString()).doesNotContain(nurse,password);
        var command=Map.of("account","NTEST","revision",s.get("revision"),"until",s.get("until"),
            "portal",s.get("portal"),"expectedCount",1,"reason","轮班结束");
        expect(nurse,"POST",path+"revoke",command,403);
        post(root,path+"revoke",command);
        expect(nurse,"GET","/board",null,401);
        expect(root,"POST",path+"revoke",command,409);
    }
}

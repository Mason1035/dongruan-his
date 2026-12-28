package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import cn.dongruan.his.common.Domain.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class AssistantConfigTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    @Autowired IdentityDirectory directory;
    private static final String BASE="/admin/assistant/";
    private static final String SETTINGS=BASE+"settings", DOCS=BASE+"documents";
    private final String fixture = "sk-" + key().replace("-", "");

    private Map<String,Object> change(int rev, boolean enabled, String action) {
        return Map.of("model","deepseek-flash", "topK",2, "revision",rev, "enabled",enabled,
                "keyAction",action, "apiKey",action.equals("REPLACE") ? fixture : "");
    }

    @Test
    void onlySuperAdminCanReadChangePreviewOrProbe() throws Exception {
        expect("", "GET", SETTINGS, null, 401);
        for (String account : new String[]{"M001","PATIENT","REG","DOCTOR"}) {
            String token=role(account);
            expect(token,"GET",SETTINGS,null,403);
            expect(token,"GET",DOCS,null,403);
            expect(token,"PUT",SETTINGS,change(0,false,"REPLACE"),403);
            expect(token,"PUT",DOCS,Map.of(),403);
            expect(token,"POST",BASE+"preview",Map.of("question","怎么挂号"),403);
            expect(token,"POST",BASE+"connection",Map.of("revision",0),403);
        }
        assertThat(get(role("ADMIN"),SETTINGS).path("hasKey").asBoolean()).isFalse();
    }

    @Test
    void writesOnlyEncryptedKeyChecksRevisionAndCanClear() throws Exception {
        String token=role("ROOT");
        int rev=get(token,SETTINGS).path("revision").asInt();
        expect(token,"PUT",SETTINGS,change(rev,true,"KEEP"),409);
        expect(token,"POST",BASE+"connection",Map.of("revision",rev),409);
        var response=expect(token,"PUT",SETTINGS,change(rev,true,"REPLACE"),200);
        assertThat(response.toString()).doesNotContain(fixture,"apiKey","keyCipher");
        assertThat(response.path("hasKey").asBoolean()).isTrue();
        String cipher=db.queryForObject("SELECT key_cipher FROM assistant_profile WHERE id=1",String.class);
        assertThat(cipher).isNotBlank().doesNotContain(fixture);
        assertThat(get(token,"/admin/directory").toString()).doesNotContain(fixture,cipher);
        assertThat(get(token,"/hello").path("ai").asBoolean()).isTrue();
        assertThat(post(token,"/help",Map.of("question","怎样取药")).path("mode").asText()).isEqualTo("本地知识库");
        assertThat(post(token,BASE+"preview",Map.of("question","怎样取药","useModel",true)).path("mode")
                .asText()).isEqualTo("本地知识库");
        expect(token,"PUT",SETTINGS,change(rev,false,"CLEAR"),409);
        expect(token,"PUT",SETTINGS,change(rev+1,false,"KEEP"),200);
        assertThat(get(token,SETTINGS).path("hasKey").asBoolean()).isTrue();
        assertThat(get(token,"/hello").path("ai").asBoolean()).isFalse();
        var cleared=expect(token,"PUT",SETTINGS,change(rev+2,true,"CLEAR"),200);
        assertThat(cleared.path("hasKey").asBoolean()).isFalse();
        assertThat(cleared.path("enabled").asBoolean()).isFalse();
        assertThat(db.queryForObject("SELECT key_cipher FROM assistant_profile WHERE id=1",String.class)).isNull();
    }

    @Test
    void restartsWithSameProtectionKeyAndFailsClosedIfChanged() {
        var root = new Actor(Role.ADMIN, "教学管理员", null, "ROOT", null, "", null, 1);
        var config = new AssistantSettings(db,directory,"","deepseek-flash","12".repeat(32),"jdbc:mysql:test");
        int rev = config.view().revision();
        var req = new AssistantSettings.Change(true,"deepseek-v4-pro",3,rev,"REPLACE",fixture);
        config.save(req,root);
        var restarted=new AssistantSettings(db,directory,"","deepseek-flash","12".repeat(32),"jdbc:mysql:test");
        assertThat(restarted.current().apiKey()).isEqualTo(fixture);
        var rotated=new AssistantSettings(db,directory,"","deepseek-flash","34".repeat(32),"jdbc:mysql:test");
        assertThat(rotated.current().enabled()).isFalse();
        assertThat(rotated.view().keyError()).isTrue();
        var missing=new AssistantSettings(db,directory,"","deepseek-flash","","jdbc:mysql:test");
        assertThat(missing.view().canStoreKey()).isFalse();
        assertThatThrownBy(() -> missing.save(new AssistantSettings.Change(true,"deepseek-flash",1,rev+1,
                "REPLACE",fixture),root)).isInstanceOf(Fault.class).hasMessageContaining("HIS_RAG_MASTER_KEY");
    }

    @Test
    void rejectsUnknownModelInvalidRangeAndKeys() throws Exception {
        String token = role("ROOT");
        int rev=get(token,SETTINGS).path("revision").asInt();
        for (var form : java.util.List.of(
                Map.of("model","unknown","topK",2,"revision",rev,"enabled",false,"keyAction","KEEP"),
                Map.of("model","deepseek-flash","topK",6,"revision",rev,"enabled",false,"keyAction","KEEP"),
                Map.of("model","deepseek-flash","topK",1,"revision",rev,"enabled",true,"keyAction","REPLACE","apiKey","bad")
                )) expect(token,"PUT",SETTINGS,form,400);
        assertThat(get(token,SETTINGS).path("revision").asInt()).isEqualTo(rev);
    }

    @Test
    void draftsAreHiddenAndChangesImmediatelyAffectRetrieval() throws Exception {
        String root=role("ROOT"), patient=newTestPatient();
        String q="蓝杉储物柜";
        var document=new java.util.HashMap<String,Object>(Map.of("title",q,"keywords","蓝杉储物柜 寄存柜",
                "body","请到大厅办理。\n蓝杉储物柜位于教学区西门。","published",false,"allowModel",false));
        expect(root,"PUT",DOCS,document,200);
        var question=Map.of("question",q);
        assertThat(post(patient,"/help",question).path("sources")).isEmpty();
        var item=get(root,DOCS+"?query="+q).at("/documents/0");
        document.put("id", item.path("id").asLong());
        document.put("revision",1);
        document.put("published",true);
        expect(root,"PUT",DOCS,document,200);
        var result=post(patient,"/help",question);
        assertThat(result.path("answer").asText()).contains("西门");
        assertThat(result.at("/references/0/revision").asInt()).isEqualTo(2);
        assertThat(result.at("/references/0/section").asInt()).isEqualTo(2);
        assertThat(post(root,BASE+"preview",question).path("references")).isEqualTo(result.path("references"));
        expect(root,"PUT",DOCS,document,409);
        document.put("revision",2);
        document.put("published",false);
        expect(root,"PUT",DOCS,document,200);
        assertThat(post(patient,"/help",question).path("sources")).isEmpty();
        document.put("body","禁止录入 " + fixture);
        expect(root,"PUT",DOCS,document,400);
    }
}

package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class KnowledgeImportTest extends ClinicSupport {
    private static final String BASE = "/admin/assistant/documents";
    private static final String IMPORT = BASE + "/import";
    @Autowired JdbcTemplate db;
    private final Map<String,String> one = Map.of("title","睡眠与犯困","body","规律作息有助于白天保持清醒。","keywords","犯困 规律作息");
    private final Map<String,String> two = Map.of("title","星湖借伞","body","请在星湖借伞处登记。");
    private final Map<String,Object> both = Map.of("documents",List.of(one,two),"published",true);

    @Test void importIsRootOnlyVersionedLocalAndSearchableImmediately() throws Exception {
        String root = role("ROOT"), patient = newTestPatient();
        for (String who : List.of(patient,role("M001"),role("DOCTOR"))) expect(who,"POST",IMPORT,both,403);
        assertThat(post(root,IMPORT,both).asInt()).isEqualTo(2);
        var item = get(root,BASE+"?query=星湖借伞").at("/documents/0");
        assertThat(item.path("allowModel").asBoolean()).isFalse();
        assertThat(item.path("keywords").asText()).isEqualTo("星湖借伞");
        assertThat(get(root,BASE+"/"+item.path("id").asLong()+"/history").size()).isEqualTo(1);
        var question = Map.of("question","这几天总犯困","healthConsent",true);
        var answer = post(patient,"/help",question);
        assertThat(answer.path("answer").asText()).contains("规律作息");
        assertThat(answer.path("mode").asText()).isEqualTo("健康科普 · 院内知识库");
        assertThat(answer.path("feedbackTicket").asText("")).isBlank();
        assertThat(post(root,"/admin/assistant/preview",question).at("/references/0/title").asText()).isEqualTo("睡眠与犯困");
        assertThat(post(patient,"/help",Map.of("question","星湖借伞")).path("answer").asText()).contains("登记");
    }

    @Test void draftsAreNotIndexedAndMixedBatchesNeverPartiallyOverwrite() throws Exception {
        String root = role("ROOT"), patient = newTestPatient();
        post(root,IMPORT,Map.of("documents",List.of(two),"published",false));
        assertThat(post(patient,"/help",Map.of("question","星湖借伞")).path("sources")).isEmpty();
        expect(root,"POST",IMPORT,both,409);
        expect(root,"POST",IMPORT,Map.of("documents",List.of(one,one),"published",true),409);
        expect(root,"POST",IMPORT,Map.of("documents",List.of(one,Map.of("title","问题条目",
                "body","手机号 １３８ ００００ ００００")),"published",true),400);
        expect(root,"POST",IMPORT,Map.of("documents",List.of(),"published",false),400);
        assertThat(get(root,BASE+"?query=睡眠与犯困").path("total").asInt()).isZero();
        assertThat(get(root,BASE+"?query=星湖借伞").at("/documents/0/published").asBoolean()).isFalse();
    }

    @Test void unconfiguredHealthQuestionIsNotTrackedOrSent() throws Exception {
        String patient = newTestPatient();
        var count = db.queryForObject("SELECT COUNT(*) FROM assistant_metric",Integer.class);
        var response = post(patient,"/help",Map.of("question","最近总是胃痛怎么回事","healthConsent",true));
        assertThat(response.path("mode").asText()).isEqualTo("健康问答未开启");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM assistant_metric",Integer.class)).isEqualTo(count);
    }
}

package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class AssistantSignalsTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    private static final String ADMIN = "/admin/assistant/";
    private static final String VOTE = "/help/feedback";

    @Test void votesCannotBeReplayedSharedAcrossSessionsOrUsedToLogFreeText() throws Exception {
        String person = role("PATIENT"), another = role("PATIENT"), root = role("ROOT");
        int before = db.queryForObject("SELECT COUNT(*) FROM assistant_metric", Integer.class);
        var emergency = post(person, "/help", Map.of("question", "呼吸困难"));
        assertThat(emergency.path("feedbackTicket").asText("")).isEmpty();
        var response = post(person, "/help", Map.of("question", "私密标记A，取药带什么"));
        var ticket = response.path("feedbackTicket").asText();
        assertThat(ticket).hasSize(36);
        assertThat(response.path("sources").size()).isPositive();
        assertThat(response.path("answer").asText()).doesNotContain("私密标记A");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM assistant_metric", Integer.class)).isEqualTo(before+1);
        var vote = Map.of("ticket",ticket, "useful",false, "reason","UNCLEAR");
        expect("", "POST", VOTE, vote, 401);
        expect(another, "POST", VOTE, vote, 409);
        expect(person, "POST", VOTE, Map.of("ticket", ticket,"useful",false,"reason","私密标记B"),400);
        post(person, VOTE, vote);
        expect(person, "POST", VOTE, vote, 409);
        var stored = db.queryForList("SELECT * FROM assistant_metric").toString();
        assertThat(stored).doesNotContain("私密标记", ticket, person, response.path("answer").asText());
        post(person, "/help", Map.of("question","zxqtrfghjjx"));
        var data = get(root, ADMIN+"insights?days=7");
        assertThat(data.path("buckets").toString()).contains("MISS", "HIT", "处方取药", "\"unclear\":1");
        assertThat(data.toString()).doesNotContain(ticket, "私密标记", "zxqtrfghjjx", "receipt", "patientId");
        expect(root, "GET", ADMIN+"insights?days=8",null,400);
    }

    @Test void protectedReportsAndPreviewsDoNotInflateStatistics() throws Exception {
        String root = role("ROOT");
        for (String role : new String[]{"M001","DOCTOR","PATIENT"}) {
            String token = role(role);
            expect(token, "GET", ADMIN+"insights",null,403);
            expect(token, "GET", ADMIN+"documents/1/history",null,403);
            expect(token, "POST", ADMIN+"evaluate",null,403);
            expect(token, "POST", ADMIN+"evaluate-draft", Map.of(),403);
        }
        int before = db.queryForObject("SELECT COUNT(*) FROM assistant_metric", Integer.class);
        var all = post(root, ADMIN+"evaluate", Map.of());
        assertThat(all.size()).isEqualTo(27);
        for (var row : all) assertThat(row.path("correct").asBoolean()).as(row.toString()).isTrue();
        post(root, ADMIN+"preview",Map.of("question","如何挂号"));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM assistant_metric", Integer.class)).isEqualTo(before);
    }

    @Test void dryRunHighlightsRegressionsWithoutPublishingTheCandidate() throws Exception {
        String root = role("ROOT");
        String topic = "第一次看病要走哪些流程";
        var draft = Map.of("id",0,"title","模拟争抢首次挂号关键词","keywords",topic,"body","测试文档仅用于评估。",
                           "published",true, "allowModel",true, "revision",0);
        var comparison = post(root, ADMIN+"evaluate-draft", draft);
        assertThat(comparison.get(0).path("previous").asText()).isEqualTo("第一次来门诊");
        assertThat(comparison.get(0).path("found").asText()).isEqualTo(draft.get("title"));
        assertThat(comparison.get(0).path("correct").asBoolean()).isFalse();
        assertThat(get(root,ADMIN+"documents").toString()).doesNotContain("模拟争抢首次挂号关键词");
        assertThat(post(role("PATIENT"),"/help",Map.of("question",topic))
                .at("/references/0/title").asText()).isEqualTo("第一次来门诊");
    }

    @Test void documentVersionsIncludeDraftAndRetainWithdrawalWithoutOverwrite() throws Exception {
        String root = role("ROOT");
        String docs = ADMIN+"documents";
        var draft = Map.of("id",0,"title","教学反馈路径","keywords","办理路径","body","第一版流程",
                           "published",false, "allowModel",false, "revision",0);
        expect(root, "PUT", docs, draft, 200);
        int id = db.queryForObject("SELECT id FROM rag_document WHERE title='教学反馈路径'", Integer.class);
        var published = Map.of("id",id,"title","教学反馈办理","keywords","反馈办理","body","第二版流程",
                           "published",true, "allowModel",true, "revision",1);
        expect(root,"PUT",docs,published,200);
        expect(root,"PUT",docs,published,409);
        expect(root,"PUT",docs,Map.of("id",id,"title","教学反馈办理","keywords","反馈办理","body","第二版流程",
                           "published",false,"allowModel",true,"revision",2),200);
        var versions = get(root,docs+"/"+id+"/history");
        assertThat(versions.size()).isEqualTo(3);
        assertThat(versions.get(0).path("allowModel").asBoolean()).isFalse();
        assertThat(versions.get(1).path("allowModel").asBoolean()).isTrue();
        assertThat(versions.get(2).path("body").asText()).isEqualTo("第一版流程");
    }
}

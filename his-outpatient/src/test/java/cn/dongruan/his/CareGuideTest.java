package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CareGuideTest extends ClinicSupport {
    private String patient() throws Exception {
        String pwd = "Guide-" + key();
        var card = post("", "/account/register", Map.of("idNumber", testIdentity(32, "男"), "name", "模拟就诊人", "age", 32, "gender", "男",
                "password", pwd, "confirmed", true));
        return post("", "/login", Map.of("account", card.path("card").asText(), "password", pwd))
                .path("token").asText();
    }

    @Test
    void emergencyAndAmbiguousQuestionsCannotCreateOutpatientRecommendations() throws Exception {
        String p = patient();
        for (String q : List.of("胸口痛挂哪个科", "孩子抽搐挂哪个科", "胸 痛还可以挂明天心血管内科吗", "呼吸困难能吃什么药")) {
            var response = post(p, "/help", Map.of("question", q));
            assertThat(response.path("mode").asText()).isEqualTo("急诊提示");
            assertThat(response.path("answer").asText()).contains("120");
            assertThat(response.path("slots")).isEmpty();
        }
        for (String q : List.of("眼睛和胃不舒服看哪个科", "咳嗽用什么药挂哪个科", "听不清挂哪科")) {
            var response = post(p, "/help", Map.of("question", q));
            assertThat(response.path("slots")).isEmpty();
            assertThat(response.path("destination").isNull() || response.path("destination").isMissingNode()).isTrue();
        }
        var child = post(p, "/help", Map.of("question", "小孩咳嗽挂什么科"));
        assertThat(child.path("destination").asText()).isEqualTo("儿科");
        assertThat(child.at("/slots/0/department").asText()).isEqualTo("儿科");
    }

    @Test
    void explainsTransferAndWaitlistWithoutPlacingOrder() throws Exception {
        String p = patient();
        int before = get(p, "/board").path("visits").size();
        assertThat(post(p, "/help", Map.of("question", "医生临时停诊了怎么办")).path("answer").asText())
                .contains("改约", "退号");
        assertThat(post(p, "/help", Map.of("question", "换医生需要重新挂号吗")).path("answer").asText())
                .contains("同科", "差价");
        assertThat(post(p, "/help", Map.of("question", "候补有号后能保留多久")).path("answer").asText())
                .contains("10", "候补");
        assertThat(get(p, "/board").path("visits").size()).isEqualTo(before);
    }
}

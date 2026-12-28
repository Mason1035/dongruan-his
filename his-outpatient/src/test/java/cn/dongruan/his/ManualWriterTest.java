package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import cn.dongruan.his.common.Domain.Actor;
import cn.dongruan.his.common.Domain.Role;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ManualWriterTest {
    private final RestClient.Builder client = RestClient.builder().baseUrl("https://api.deepseek.com");
    private final MockRestServiceServer mock = MockRestServiceServer.bindTo(client).build();
    private final ManualWriter writer = new ManualWriter("fixture", "deepseek-flash", client.build());
    private final Actor actor = new Actor(Role.PATIENT, "模拟雨禾", 1729L);

    @Test
    void onlySendsManualText() {
        mock.expect(requestTo("https://api.deepseek.com/chat/completions"))
                .andExpect(header("Authorization", "Bearer fixture"))
                .andExpect(jsonPath("$.model").value("deepseek-flash"))
                .andExpect(jsonPath("$.thinking.type").value("disabled"))
                .andExpect(jsonPath("$.messages[0].content", containsString("药房取药")))
                .andExpect(content().string(not(containsString("模拟雨禾"))))
                .andExpect(content().string(not(containsString("1729"))))
                .andExpect(content().string(not(containsString("测试标记"))))
                .andRespond(withSuccess("""
               {"choices":[{"finish_reason":"stop","message":{"content":"请前往一楼门诊药房。"}}]}
               """, MediaType.APPLICATION_JSON));
        var response =
                new HelpDesk(writer, null).answer("我是模拟雨禾，卡号1729，测试标记，如何取药？", actor);
        mock.verify();
        assertThat(response.mode()).startsWith("DeepSeek");
        assertThat(response.answer()).isEqualTo("请前往一楼门诊药房。");
        assertThat(response.sources()).contains("药房取药");
    }

    @Test
    void handlesServiceFailureAndIncompleteOutput() {
        mock.expect(anything()).andRespond(withServerError());
        mock.expect(anything()).andRespond(withSuccess("""
          {"choices":[{"finish_reason":"length","message":{"content":"不完整的回答"}}]}
          """, MediaType.APPLICATION_JSON));
        var help = new HelpDesk(writer, null);
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = help.answer("如何取药？", actor);
            assertThat(response.mode()).startsWith("本地检索");
            assertThat(response.answer()).contains("一楼门诊药房").doesNotContain("不完整");
        }
        mock.verify();
    }
}

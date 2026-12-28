package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import cn.dongruan.his.common.Domain.Actor;
import cn.dongruan.his.common.Domain.Role;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AssistantProviderTest {
    private final RestClient.Builder client = RestClient.builder().baseUrl("https://api.deepseek.com");
    private final MockRestServiceServer mock = MockRestServiceServer.bindTo(client).build();
    private final ManualWriter writer = new ManualWriter("fixture", "deepseek-flash", client.build());

    @Test void connectionChecksOnlyTheModelListAndHidesProviderDiagnostics() {
        mock.expect(requestTo("https://api.deepseek.com/models"))
                .andExpect(method(org.springframework.http.HttpMethod.GET))
                .andExpect(header("Authorization","Bearer fixture"))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"deepseek-flash\"}]}",MediaType.APPLICATION_JSON));
        mock.expect(anything()).andRespond(withUnauthorizedRequest().body("private upstream error fixture"));
        assertThat(writer.probe(writer.profile()).available()).isTrue();
        var refused=writer.probe(writer.profile());
        assertThat(refused.available()).isFalse();
        assertThat(refused.message()).doesNotContain("fixture","private");
        mock.verify();
    }

    @Test void modelConsentAndClinicalBoundariesAreEnforcedBeforeRequests() {
        var desk = new HelpDesk(writer,null);
        var patient = new Actor(Role.PATIENT,"模拟病人",123L);
        assertThat(desk.answer("怎样取药",patient,false).mode()).isEqualTo("本地知识库");
        assertThat(desk.answer("解读检查报告",patient,true).mode()).isEqualTo("范围提示");
        assertThat(desk.answer("天气预报",patient,true).sources()).isEmpty();
        mock.verify();
    }

    @Test void rejectsNumbersWithoutEvidenceAndExternalLinks() {
        for (String text : List.of("请缴99元","前往https://invalid.example","依据不足","已帮你付款")) {
            mock.expect(anything()).andRespond(withSuccess(
                    "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\""+text+"\"}}]}",
                    MediaType.APPLICATION_JSON));
        }
        for (int n=0;n<4;n++)
            assertThat(writer.write(writer.profile(),List.of(new HelpDesk.Article("取药","","到门诊药房核对"))))
                    .isEmpty();
        mock.verify();
    }
}

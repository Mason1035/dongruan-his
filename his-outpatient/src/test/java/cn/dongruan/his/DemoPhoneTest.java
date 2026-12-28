package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;

class DemoPhoneTest extends ClinicSupport {
    private static final String URL = "/account/phone", PASSWORD = "Example-Mobile-15";
    @Autowired JdbcTemplate db;

    private class Browser {
        Cookie login, phone;
        String token = "";
        long card;

        JsonNode call(String path, Object body, int expected) throws Exception {
            var req = request(body == null ? HttpMethod.GET : HttpMethod.POST, "/api" + path)
                    .header("X-Portal", "patient").header("X-Session", token);
            if (login != null) req.cookie(login);
            if (phone != null) req.cookie(phone);
            if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
            MockHttpServletResponse res = mvc.perform(req).andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn().getResponse();
            var reply = json.readTree(res.getContentAsByteArray());
            assertThat(res.getStatus()).as("%s %s", path, reply.path("msg")).isEqualTo(expected);
            var data = reply.path("list");
            if (expected == 200 && data.has("token")) {
                token = data.path("token").asText();
                login = res.getCookie("dr_" + token);
                assertThat(login.isHttpOnly()).isTrue();
            }
            if (expected == 200 && path.equals(URL + "/bind")) {
                phone = res.getCookie("dr_phone_" + data.path("binding").asText());
                assertThat(phone.isHttpOnly()).isTrue();
                assertThat(phone.getPath()).isEqualTo("/api/account/phone");
                assertThat(res.getHeader("Set-Cookie")).contains("SameSite=Strict");
            }
            return data;
        }

        JsonNode code(String mobile, String type) throws Exception {
            var message = call(URL + "/" + type + "-code", Map.of("mobile", mobile), 200);
            assertThat(message.get("demoCode").asText()).matches("[0-9]{6}");
            assertThat(message.toString()).doesNotContain(mobile);
            return message;
        }

        void register() throws Exception {
            card = post("", "/account/register", Map.of("idNumber", testIdentity(22, "女"), "name", "模拟手机", "age", 22, "gender", "女",
                    "password", PASSWORD, "confirmed", true)).path("card").asLong();
            signIn(card);
        }

        void signIn(long id) throws Exception {
            call("/login", Map.of("account", Long.toString(id), "password", PASSWORD), 200);
        }
    }

    private Map<String, Object> bind(String mobile, JsonNode code, String password, String binding) {
        return Map.of("mobile", mobile, "challenge", code.get("challenge").asText(),
                "code", code.get("demoCode").asText(), "password", password, "binding", binding, "confirmed", true);
    }

    @Test
    void onlyTheEnrolledHandsetCanLoginAndUnbindingEndsOtherSessions() throws Exception {
        String mobile = "13900001121";
        var owner = new Browser();
        owner.register();
        assertThat(owner.call(URL, null, 200).get("masked").asText()).isEmpty();
        owner.call(URL + "/bind-code", Map.of("mobile", "000"), 400);
        var code = owner.code(mobile, "bind");
        owner.call(URL + "/bind-code", Map.of("mobile", mobile), 429);
        owner.call(URL + "/bind", bind(mobile, code, "incorrect", ""), 403);
        owner.call(URL + "/bind", bind("13900001122", code, PASSWORD, ""), 403);
        var session = new Browser();
        session.signIn(owner.card);
        session.call(URL + "/bind", bind(mobile, code, PASSWORD, ""), 409);
        var bound = owner.call(URL + "/bind", bind(mobile, code, PASSWORD, ""), 200);
        String reference = bound.get("binding").asText();
        assertThat(bound.get("masked").asText()).isEqualTo("139****1121");
        assertThat(owner.call(URL, null, 200).get("trusted").asBoolean()).isTrue();
        session.call("/board", null, 401);
        var stranger = new Browser();
        stranger.call(URL + "/login-code", Map.of("mobile", mobile), 403);
        stranger.call(URL + "/login-code", Map.of("mobile", "13900001127"), 403);
        var handset = new Browser();
        handset.phone = owner.phone;
        var loginCode = handset.code(mobile, "login");
        var credentials = Map.of("mobile", mobile, "challenge", loginCode.path("challenge").asText(),
                "code", loginCode.path("demoCode").asText());
        stranger.call(URL + "/login", credentials, 403);
        var signed = handset.call(URL + "/login", credentials, 200);
        assertThat(signed.at("/actor/role").asText()).isEqualTo("PATIENT");
        assertThat(signed.at("/actor/ownerId").asLong()).isEqualTo(owner.card);
        assertThat(handset.call("/board", null, 200).at("/profile/id").asLong()).isEqualTo(owner.card);
        handset.call("/admin/directory", null, 403);
        handset.call(URL + "/login", credentials, 409);
        owner.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", "stale", "confirmed", true), 409);
        owner.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", reference, "confirmed", true), 200);
        handset.call(URL + "/login-code", Map.of("mobile", mobile), 403);
        handset.call("/board", null, 401);
        owner.call("/logout", Map.of(), 200);
        owner.call(URL, null, 401);
    }

    @Test
    void numbersAreUniqueAndPasswordRotationInvalidatesTheHandset() throws Exception {
        String number = "13900001136";
        var a = new Browser();
        var b = new Browser();
        a.register();
        b.register();
        a.call(URL + "/bind", bind(number, a.code(number, "bind"), PASSWORD, ""), 200);
        b.call(URL + "/bind", bind(number, b.code(number, "bind"), PASSWORD, ""), 409);
        assertThat(b.call(URL, null, 200).path("binding").asText()).isEmpty();
        var store = db.queryForMap("SELECT * FROM demo_phone WHERE card_id=?", a.card);
        assertThat(store.toString()).doesNotContain(number, a.phone.getValue());
        assertThat(db.queryForList("SELECT action_name FROM identity_event").toString()).doesNotContain(number);
        a.call("/account/password", Map.of("original", PASSWORD, "password", "Another-Example-21"), 200);
        a.call(URL + "/login-code", Map.of("mobile", number), 403);
        a.call("/board", null, 401);
    }

    @Test
    void familyDelegationOtherPortalsAndNonLocalRequestsCannotEnroll() throws Exception {
        var proxy = new Browser();
        var member = new Browser();
        proxy.register();
        member.register();
        var invite = member.call("/account/invite", Map.of(), 200);
        proxy.call("/account/link", Map.of("code", invite.asText()), 200);
        proxy.call("/account/switch", Map.of("card", member.card), 200);
        proxy.call(URL, null, 403);
        proxy.call(URL + "/bind-code", Map.of("mobile", "13900001140"), 403);
        proxy.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", "", "confirmed", true), 403);
        for (String portal : new String[] {"workbench", "admin", "patient", ""}) {
            var req = request(HttpMethod.POST, "/api" + URL + "/login-code").header("X-Portal", portal)
                    .contentType(MediaType.APPLICATION_JSON).content("{}");
            if (portal.equals("patient")) req.with(r -> { r.setRemoteAddr("192.0.2.12"); return r; });
            mvc.perform(req).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.msg").value("模拟短信仅对本机实训的患者入口开放"));
        }
    }
}

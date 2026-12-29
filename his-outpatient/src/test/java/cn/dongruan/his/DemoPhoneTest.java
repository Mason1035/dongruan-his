package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class DemoPhoneTest extends ClinicSupport {
    private static final String URL = "/account/phone", PASSWORD = "Example-Mobile-15";
    @Autowired JdbcTemplate db;

    private class Browser {
        // H2 only accepts loopback. Use distinct local clients for the second device and its rate limit.
        private final String address;
        Browser() { this("127.0.0.1"); }
        Browser(String address) { this.address = address; }
        Cookie login;
        String token = "";
        long card;

        JsonNode call(String path, Object body, int expected) throws Exception {
            var req = request(body == null ? HttpMethod.GET : HttpMethod.POST, "/api" + path)
                    .header("X-Portal", "patient").header("X-Session", token)
                    .with(r -> { r.setRemoteAddr(address); return r; });
            if (login != null) req.cookie(login);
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
            assertThat(res.getHeaders("Set-Cookie")).noneMatch(c -> c.startsWith("dr_phone_"));
            if (path.equals(URL + "/reset-password") || path.equals(URL + "/reset-code")) {
                assertThat(res.getCookies()).isEmpty();
                assertThat(data.has("token")).isFalse();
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
    void patientCanUseAllThreeAccountsButNeverTheSmsCode() throws Exception {
        var owner = new Browser();
        String id = "51999920000229001X", number = "13100002031";
        int age = java.time.Period.between(java.time.LocalDate.of(2000, 2, 29), today).getYears();
        long card = post("", "/account/register", Map.of("idNumber", id, "name", "模拟测试", "age", age,
                "gender", "男", "password", PASSWORD, "confirmed", true)).path("card").asLong();
        owner.signIn(card);
        owner.call(URL + "/bind", bind(number, owner.code(number, "bind"), PASSWORD, ""), 200);
        var smsCode = owner.code(number, "reset").path("demoCode").asText();
        for (String input : new String[] {id, "  " + id.toLowerCase() + "  ", number, Long.toString(card)}) {
            var next = new Browser("::1");
            next.call("/login", Map.of("account", input, "password", smsCode), 401);
            next.call("/board", null, 401);
            var result = next.call("/login", Map.of("account", input, "password", PASSWORD), 200);
            assertThat(result.at("/actor/account").asText()).isEqualTo(Long.toString(card));
            assertThat(result.at("/actor/role").asText()).isEqualTo("PATIENT");
            assertThat(result.toString()).doesNotContain(number, id, PASSWORD);
            assertThat(next.call("/board", null, 200).at("/profile/id").asLong()).isEqualTo(card);
        }
        for (String wrong : new String[] {"13100002032", id.substring(0, 17) + "1", id, number}) {
            mvc.perform(request(HttpMethod.POST, "/api/login").header("X-Portal", "patient")
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
                    Map.of("account", wrong, "password", "Never-The-Password-26"))))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.msg").value("账号或密码不正确"))
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
        for (String portal : new String[] {"admin", "workbench"}) {
            for (String input : new String[] {number, id}) {
                mvc.perform(request(HttpMethod.POST, "/api/login").header("X-Portal", portal)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
                                Map.of("account", input, "password", PASSWORD))))
                        .andExpect(status().is4xxClientError()).andExpect(header().doesNotExist("Set-Cookie"));
            }
        }
        assertThat(db.queryForList("SELECT account_no FROM login_session WHERE owner_id=?", String.class, card))
                .isNotEmpty().containsOnly(Long.toString(card));
        assertThat(db.queryForList("SELECT actor, action_name FROM identity_event").toString()).doesNotContain(number, id);
        assertThat(new cn.dongruan.his.common.Domain.Login(number, PASSWORD).toString()).doesNotContain(number, PASSWORD);
    }

    @Test
    void changingOrRemovingTheNumberChangesWhichAccountsCanSignIn() throws Exception {
        var owner = new Browser("::1");
        String first = "13500002112", second = "13500002113";
        owner.register();
        var link = owner.call(URL + "/bind", bind(first, owner.code(first, "bind"), PASSWORD, ""), 200);
        var another = new Browser();
        another.call("/login", Map.of("account", first, "password", PASSWORD), 200);
        var changed = owner.call(URL + "/bind", bind(second, owner.code(second, "bind"), PASSWORD,
                link.path("binding").asText()), 200);
        another.call("/board", null, 401);
        another.call("/login", Map.of("account", first, "password", PASSWORD), 401);
        another.call("/login", Map.of("account", second, "password", PASSWORD), 200);
        owner.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", changed.path("binding").asText(),
                "confirmed", true), 200);
        another.call("/board", null, 401);
        another.call("/login", Map.of("account", second, "password", PASSWORD), 401);
        another.signIn(owner.card);
    }

    @Test
    void patientLoginLimitIsSharedAcrossCardPhoneAndIdentityNumber() throws Exception {
        String id = testIdentity(22, "男"), number = "13600002112";
        var owner = new Browser("::1");
        long card = post("", "/account/register", Map.of("idNumber", id, "name", "限流实训", "age", 22,
                "gender", "男", "password", PASSWORD, "confirmed", true)).path("card").asLong();
        owner.signIn(card);
        owner.call(URL + "/bind", bind(number, owner.code(number, "bind"), PASSWORD, ""), 200);
        String[] inputs = {id, number, Long.toString(card)};
        var device = new Browser();
        for (int i = 0; i < 16; i++)
            device.call("/login", Map.of("account", inputs[i % inputs.length], "password", "Not-Matching-42"), 401);
        for (String input : inputs)
            device.call("/login", Map.of("account", input, "password", PASSWORD), 429);
    }

    @Test
    void enrollmentNeedsPasswordAndCurrentSessionAndUnbindingRevokesReset() throws Exception {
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
        assertThat(owner.call(URL, null, 200)).isEqualTo(bound);
        assertThat(bound.has("trusted")).isFalse();
        session.call("/board", null, 401);
        var other = new Browser("::1");
        other.call(URL + "/reset-code", Map.of("mobile", "13900001127"), 403);
        var proof = reset(mobile, other.code(mobile, "reset"));
        var wrong = new java.util.HashMap<>(proof);
        wrong.put("code", "bad");
        other.call(URL + "/reset-password", wrong, 403);
        other.call("/board", null, 401);
        owner.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", "stale", "confirmed", true), 409);
        owner.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", reference, "confirmed", true), 200);
        owner.call(URL + "/reset-password", proof, 403);
        owner.call("/logout", Map.of(), 200);
        owner.call(URL, null, 401);
    }

    private Map<String, Object> reset(String number, JsonNode otp) {
        return Map.of("mobile", number, "challenge", otp.get("challenge").asText(),
                "code", otp.get("demoCode").asText(), "password", "Reset-Mobile-26");
    }

    @Test
    void registrationIsAtomicAndCrossDeviceResetCannotSignIn() throws Exception {
        var b = new Browser();
        String number = "13100000001";
        var registration = b.code(number, "register");
        var data = new java.util.HashMap<>(reset(number, registration));
        data.putAll(Map.of("idNumber", testIdentity(21, "女"), "gender", "女", "age", 21, "name", "建卡绑号",
                "confirmed", true, "password", PASSWORD));
        data.put("mobile", "12900000001");
        b.call("/account/register", data, 400);
        data.put("mobile", number);
        data.put("code", "invalid");
        b.call("/account/register", data, 403);
        data.put("code", registration.get("demoCode").asText());
        var created = b.call("/account/register", data, 200);
        assertThat(created.path("masked").asText()).isEqualTo("131****0001");
        assertThat(created.has("code")).isFalse();
        assertThat(created.toString()).doesNotContain(number, PASSWORD);
        long card = created.path("card").asLong();
        assertThat(db.queryForObject("SELECT recovery_hash FROM card_security WHERE card_id=?", String.class, card)).isEmpty();
        var owner = new Browser();
        owner.signIn(card);
        var trustee = new Browser();
        trustee.register();
        trustee.call("/account/link", Map.of("code", owner.call("/account/invite", Map.of(), 200).asText()), 200);
        trustee.call("/account/switch", Map.of("card", card), 200);
        b.call(URL + "/reset-password", reset(number, registration), 409);
        var fresh = new Browser("::1");
        var code = fresh.code(number, "reset");
        assertThat(code.toString()).doesNotContain(number, "131****0001", "card");
        b.call(URL + "/reset-code", Map.of("mobile", number), 429);
        var proof = reset(number, code);
        var result = fresh.call(URL + "/reset-password", proof, 200);
        assertThat(result.path("card").asLong()).isEqualTo(card);
        assertThat(result.has("token") || result.has("code")).isFalse();
        assertThat(fresh.token).isEmpty();
        fresh.call("/board", null, 401);
        b.call("/board", null, 401);
        owner.call("/board", null, 401);
        trustee.call("/board", null, 401);
        b.call(URL + "/reset-password", proof, 409);
        b.call("/login", Map.of("account", "" + card, "password", PASSWORD), 401);
        b.call("/login", Map.of("account", "" + card, "password", proof.get("password")), 200);
        assertThat(b.call(URL, null, 200).path("masked").asText()).isEqualTo("131****0001");
        assertThat(db.queryForList("SELECT action_name FROM identity_event").toString())
                .doesNotContain(number, "Reset-Mobile-26");
    }

    @Test
    void retiredRoutesAreNotMapped() throws Exception {
        for (String path : new String[] {URL + "/login", URL + "/login-code", "/account/recover"}) {
            mvc.perform(request(HttpMethod.POST, "/api" + path).header("X-Portal", "patient")
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isNotFound());
        }
    }

    @Test
    void rebindAndWindowReissueInvalidatePreviousProofs() throws Exception {
        var b = new Browser();
        b.register();
        String first = "13900001162", second = "13900001163";
        String ref = b.call(URL + "/bind", bind(first, b.code(first, "bind"), PASSWORD, ""), 200)
                .get("binding").asText();
        var old = new Browser("::1");
        var previous = reset(first, old.code(first, "reset"));
        b.call(URL + "/bind", bind(second, b.code(second, "bind"), PASSWORD, ref), 200);
        old.call(URL + "/reset-password", previous, 403);
        var proof = reset(second, b.code(second, "reset"));
        post(role("ROOT"), "/account/reissue", Map.of("card", b.card, "name", "模拟手机", "reason", "窗口补卡",
                "requestKey", key(), "confirmed", true, "password", "Reissue-Phone-1"));
        b.call(URL + "/reset-password", proof, 403);
        b.call("/board", null, 401);
    }

    @Test
    void numbersAreUniqueAndPasswordRotationKeepsPhoneButExpiresCodes() throws Exception {
        String number = "13900001136";
        var a = new Browser();
        var b = new Browser();
        a.register();
        b.register();
        a.call(URL + "/bind", bind(number, a.code(number, "bind"), PASSWORD, ""), 200);
        b.call(URL + "/bind", bind(number, b.code(number, "bind"), PASSWORD, ""), 409);
        assertThat(b.call(URL, null, 200).path("binding").asText()).isEmpty();
        var store = db.queryForMap("SELECT * FROM demo_phone WHERE card_id=?", a.card);
        assertThat(store.toString()).doesNotContain(number);
        assertThat(db.queryForObject("SELECT handset_key FROM demo_phone WHERE card_id=?", String.class, a.card)).isBlank();
        assertThat(db.queryForList("SELECT action_name FROM identity_event").toString()).doesNotContain(number);
        var proof = reset(number, a.code(number, "reset"));
        a.call("/account/password", Map.of("original", PASSWORD, "password", "Another-Example-21"), 200);
        a.call(URL + "/reset-password", proof, 409);
        a.code(number, "reset");
        a.call("/board", null, 401);
    }

    @Test
    void legacyBindingIsPortableAndResetProofCannotMoveToAnotherCard() throws Exception {
        var a = new Browser();
        var b = new Browser();
        a.register();
        b.register();
        String number = "13800001234";
        var bound = a.call(URL + "/bind", bind(number, a.code(number, "bind"), PASSWORD, ""), 200);
        db.update("UPDATE demo_phone SET handset_key=? WHERE card_id=?", "a".repeat(64), a.card);
        var device = new Browser("::1");
        var proof = reset(number, device.code(number, "reset"));
        a.call(URL + "/unbind", Map.of("password", PASSWORD, "binding", bound.get("binding").asText(),
                "confirmed", true), 200);
        b.call(URL + "/bind", bind(number, b.code(number, "bind"), PASSWORD, ""), 200);
        device.call(URL + "/reset-password", proof, 409);
        var next = reset(number, device.code(number, "reset"));
        var result = new Browser().call(URL + "/reset-password", next, 200);
        assertThat(result.get("card").asLong()).isEqualTo(b.card);
        a.call("/board", null, 200);
        b.call("/board", null, 401);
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
            var req = request(HttpMethod.POST, "/api" + URL + "/reset-code").header("X-Portal", portal)
                    .contentType(MediaType.APPLICATION_JSON).content("{}");
            if (portal.equals("patient")) req.with(r -> { r.setRemoteAddr("192.0.2.12"); return r; });
            mvc.perform(req).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.msg").value("请在教学环境的患者入口使用模拟手机号"));
        }
    }

    @Test
    void persistentLookupRequiresTheSameKeyAndChecksNumbersOnTheServer() {
        String url = "jdbc:mysql://localhost/unused", number = "13900002721";
        var identity = new PatientIdentity(db, "be".repeat(32), url);
        var afterRestart = new PatientIdentity(db, "be".repeat(32), url);
        assertThat(identity.mobileKey(number)).isEqualTo(afterRestart.mobileKey(number))
                .isNotEqualTo(new PatientIdentity(db, "bc".repeat(32), url).mobileKey(number))
                .doesNotContain(number);
        for (String invalid : new String[] {null, "", "12900001111", "139000011112", "+8613900001111",
                " 13900001111", "1390000111a", "13900001111 ", "１３９００００１１１１"})
            assertThatThrownBy(() -> identity.mobileKey(invalid))
                    .isInstanceOf(cn.dongruan.his.common.Domain.Fault.class).hasMessageContaining("11 位");
    }

    @Test
    void publicSimulationRequiresTeachingModeHttpsAndThePatientPortal() {
        var env = new MockEnvironment();
        env.setActiveProfiles("mysql");
        var req = new MockHttpServletRequest();
        req.setRemoteAddr("192.0.2.40");
        req.addHeader("X-Portal", "patient");
        var identity = new PatientIdentity(db, "af".repeat(32), "jdbc:mysql://localhost/unused");
        var teaching = new Access(env, false, true, "Demo-Test-Secret-28");
        var ordinary = new Access(env, false, false, "Demo-Test-Secret-28");
        var service = new PatientPhone(teaching, identity, db, new DemoSms(), req);
        req.addHeader("X-Forwarded-Proto", "https");
        assertThat(service.available()).isFalse();
        req.setSecure(true);
        assertThat(service.available()).isTrue();
        assertThat(new PatientPhone(ordinary, identity, db, new DemoSms(), req).available()).isFalse();
        assertThat(new PatientPhone(teaching, new PatientIdentity(db, "", "jdbc:mysql://localhost/unused"),
                db, new DemoSms(), req).available()).isFalse();
        service.requirePortal();
        req.addHeader("Sec-Fetch-Site", "cross-site");
        assertThatThrownBy(service::requirePortal).isInstanceOf(cn.dongruan.his.common.Domain.Fault.class);
    }
}

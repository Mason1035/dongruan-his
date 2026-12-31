package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Hosted teaching flags, isolated database. No network, provider or real patient data. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:hostedVerification;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.sql.init.mode=always",
        "his.sample=true", "his.demo=false", "his.api-key="})
@ActiveProfiles("mysql")
@AutoConfigureMockMvc
class HostedVerificationTest {
    static final String ADMIN = UUID.randomUUID().toString(), REG = UUID.randomUUID().toString();
    static final String ISSUE = "/account/window-code", REGISTER = "/account/register",
            RESET = "/account/phone/reset-password", HSTS = "Strict-Transport-Security";
    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry r) {
        r.add("HIS_ADMIN_PASSWORD", () -> ADMIN);
        r.add("HIS_R001_PASSWORD", () -> REG);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;

    private JsonNode submit(String path, String session, Object body, int expected) throws Exception {
        return submitFrom("192.0.2.18", path, session, body, expected);
    }

    private JsonNode submitFrom(String client, String path, String session, Object body, int expected) throws Exception {
        var req = post("/api" + path).secure(true).with(r -> {
            r.setRemoteAddr(client);
            r.setServerName("demo.example.org");
            return r;
        }).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        if (session != null) req.header("X-Session", session);
        else req.header("X-Portal", "patient");
        var reply = mvc.perform(req).andExpect(status().is(expected))
                .andExpect(header().string(HSTS, "max-age=31536000"))
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse();
        var result = json.readTree(reply.getContentAsByteArray());
        if (!path.equals("/login")) {
            assertThat(reply.getCookies()).isEmpty();
            assertThat(result.path("list").has("token")).isFalse();
        }
        return result;
    }

    private String login(String user, String password) throws Exception {
        return submit("/login", "", Map.of("account", user, "password", password), 200).at("/list/token").asText();
    }

    @Test
    void staffApprovalPrecedesAnyAliasAndOnlyTheVerifiedFieldsCanBeRegistered() throws Exception {
        String name = "实训小云", id = ClinicSupport.testIdentity(25, "女"), number = "13100007012";
        String password = "Only-In-Tests-410";
        var fields = new HashMap<String, Object>(Map.of("name", name, "idNumber", id, "gender", "女",
                "age", 25, "mobile", number, "confirmed", true));
        var signup = new HashMap<>(fields);
        signup.put("password", password);
        fields.put("purpose", "register");
        int before = db.queryForObject("SELECT COUNT(*) FROM patient", Integer.class);
        submit(REGISTER, null, signup, 403);
        submit(ISSUE, null, fields, 401);
        String reg = login("R001", REG);
        fields.put("confirmed", false);
        submit(ISSUE, reg, fields, 409);
        fields.put("confirmed", true);
        var approval = submit(ISSUE, reg, fields, 200).path("list");
        assertThat(approval.toString()).doesNotContain(name, id, number, password);
        String code = approval.path("code").asText();
        assertThat(code).matches("[0-9]{8}");
        signup.put("code", code);
        for (var change : Map.of("name", "实训新名", "mobile", "13100007011",
                "idNumber", ClinicSupport.testIdentity(25, "女")).entrySet()) {
            var edited = new HashMap<>(signup);
            edited.put(change.getKey(), change.getValue());
            submit(REGISTER, null, edited, 403);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM patient", Integer.class)).isEqualTo(before);
        var created = submit(REGISTER, null, signup, 200).path("list");
        long card = created.path("card").asLong();
        assertThat(created.path("masked").asText()).isEqualTo("131****7012");
        assertThat(created.toString()).doesNotContain(code, id, number);
        submit(REGISTER, null, signup, 403);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM patient", Integer.class)).isEqualTo(before + 1);
        submit(ISSUE, reg, fields, 409);

        String patient = login(id, password);
        String admin = login("ROOT", ADMIN);
        var reset = Map.of("purpose", "reset", "name", name, "mobile", number, "card", card, "confirmed", true);
        submit(ISSUE, patient, reset, 403);
        submit(ISSUE, reg, reset, 403);
        submit(ISSUE, admin, Map.of("purpose", "reset", "card", card, "name", "非本人",
                "mobile", number, "confirmed", true), 409);
        String resetCode = submit(ISSUE, admin, reset, 200).at("/list/code").asText();
        submit(ISSUE, admin, reset, 429);
        String updated = "Next-Only-In-Tests-411";
        var proof = Map.of("mobile", number, "code", resetCode, "password", updated);
        submit(RESET, null, proof, 200);
        var replay = submit(RESET, null, proof, 403);
        var unknown = submit(RESET, null, Map.of("mobile", "13100007019", "code", resetCode,
                "password", updated), 403);
        assertThat(unknown).isEqualTo(replay);
        assertThat(replay.toString()).doesNotContain(number, resetCode, id);
        assertThat(login(number, updated)).isNotBlank();
        assertThat(db.queryForList("SELECT action_name FROM identity_event").toString())
                .doesNotContain(number, id, code, resetCode, updated);
    }

    @Test
    void stalePagesAndBadInputDoNotUseTheIssuanceQuota() throws Exception {
        String client = "192.0.2.59", issue = "/account/sample-card-code";
        for (int i = 0; i < 12; i++) {
            var stale = submitFrom(client, issue, null, Map.of(), 400);
            assertThat(stale.path("msg").asText()).contains("刷新页面", "建卡核验码");
            assertThat(stale.at("/list/code").isMissingNode()).isTrue();
            submitFrom(client, issue, null, Map.of("name", "模拟同学", "idNumber", "123"), 400);
        }
        var valid = Map.of("name", "模拟同学", "idNumber", ClinicSupport.testIdentity(26, "男"),
                "age", 26, "gender", "男", "mobile", "13100007209");
        submitFrom(client, issue, null, valid, 200);
        for (int i = 0; i < 12; i++) submitFrom(client, issue, null, valid, 429);
        var corrected = new HashMap<String, Object>(valid);
        corrected.put("name", "模拟同学甲");
        submitFrom(client, issue, null, corrected, 200);
    }

    @Test
    void visitorsBehindLocalProxyHaveSeparateQuotasAndReceiveRetryAfter() throws Exception {
        String client = "192.0.2.60", other = "192.0.2.61";
        String id = ClinicSupport.testIdentity(22, "女");
        for (int i = 0; i < 10; i++)
            proxiedIssue(client, id, "模拟同学" + i).andExpect(status().isOk());
        var cooldown = proxiedIssue(client, id, "模拟同学9").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.list.code").doesNotExist()).andReturn().getResponse();
        assertThat(Integer.parseInt(cooldown.getHeader("Retry-After"))).isBetween(1, 30);
        var limit = proxiedIssue(client, id, "另一个名字").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.list.code").doesNotExist()).andReturn().getResponse();
        assertThat(Integer.parseInt(limit.getHeader("Retry-After"))).isBetween(1, 60);
        proxiedIssue(other, id, "另一个名字").andExpect(status().isOk())
                .andExpect(header().doesNotExist("Retry-After"));
    }

    private org.springframework.test.web.servlet.ResultActions proxiedIssue(String client, String id, String name)
            throws Exception {
        return mvc.perform(post("/api/account/sample-card-code").header("X-Portal", "patient")
                .header("X-Forwarded-Proto", "https").header("X-Real-IP", client).header("X-Forwarded-For", client)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("name", name,
                        "idNumber", id, "age", 22, "gender", "女", "mobile", "13100007210"))));
    }

    @Test
    void forwardedAddressMustComeFromTheLoopbackProxyAndBeUnambiguous() {
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("X-Forwarded-Proto", "https");
        request.addHeader("X-Real-IP", "2001:db8::1");
        request.addHeader("X-Forwarded-For", "2001:db8::1");
        request.setRemoteAddr("192.0.2.70");
        assertThat(Access.enrollmentClient(request)).isEqualTo("192.0.2.70");
        request.setRemoteAddr("127.0.0.1");
        assertThat(Access.enrollmentClient(request)).isEqualTo("2001:db8::1");
        request.addHeader("X-Forwarded-For", "192.0.2.70");
        assertThat(Access.enrollmentClient(request)).isEqualTo("127.0.0.1");
    }

    @Test
    void typedProofMatchesAllThreeFieldsAndOnlyCreatesOneCard() throws Exception {
        String client = "192.0.2.55", issue = "/account/sample-card-code";
        String name = "模拟雨桐", id = ClinicSupport.testIdentity(30, "女"), number = "13100007201";
        var fields = Map.<String, Object>of("name", name, "idNumber", id, "age", 30, "gender", "女", "mobile", number);
        submitFrom(client, issue, null, Map.of(), 400);
        for (var change : Map.of("name", " ", "mobile", "12100007123", "idNumber", "123").entrySet()) {
            var bad = new HashMap<>(fields);
            bad.put(change.getKey(), change.getValue());
            submitFrom(client, issue, null, bad, 400);
        }
        submitFrom(client, issue, "", fields, 403);
        mvc.perform(post("/api" + issue).secure(true).header("X-Portal", "patient")
                        .header("Sec-Fetch-Site", "cross-site").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(fields)))
                .andExpect(status().isForbidden());
        var issued = submitFrom(client, issue, null, fields, 200).path("list");
        String code = issued.path("code").asText();
        assertThat(code).matches("[0-9]{8}");
        assertThat(issued.path("remainingSeconds").asInt()).isEqualTo(300);
        assertThat(issued.size()).isEqualTo(2);
        assertThat(issued.toString()).doesNotContain(id, number, name);
        submitFrom(client, issue, null, fields, 429);
        String password = UUID.randomUUID().toString();
        var signup = new HashMap<>(fields);
        signup.putAll(Map.of("confirmed", true, "password", password, "code", code, "simulated", true));
        for (var change : Map.<String, Object>of("name", "模拟另一人", "simulated", false,
                "mobile", "13100007202", "idNumber", ClinicSupport.testIdentity(30, "女")).entrySet()) {
            var edited = new HashMap<>(signup);
            edited.put(change.getKey(), change.getValue());
            submitFrom(client, REGISTER, null, edited, 403);
        }
        var result = submitFrom(client, REGISTER, null, signup, 200).path("list");
        long card = result.path("card").asLong();
        assertThat(card).isPositive();
        assertThat(result.path("masked").asText()).isEqualTo("131****7201");
        assertThat(db.queryForObject("SELECT real_name FROM patient WHERE id=?", String.class, card)).isEqualTo(name);
        submitFrom(client, REGISTER, null, signup, 403);
        submitFrom(client, RESET, null, Map.of("mobile", number, "code", code, "password", "Other-Password-600"), 403);
        for (var account : List.of(Long.toString(card), id, number)) assertThat(login(account, password)).isNotBlank();
        var reset = Map.of("purpose", "reset", "name", name, "mobile", number, "card", card, "confirmed", true);
        var resetCode = submit(ISSUE, login("ROOT", ADMIN), reset, 200).at("/list/code").asText();
        submitFrom(client, RESET, null, Map.of("mobile", number, "code", resetCode, "password", "Other-Password-600"), 200);
        assertThat(login(number, "Other-Password-600")).isNotBlank();
        assertThat(db.queryForList("SELECT action_name FROM identity_event").toString())
                .doesNotContain(id, number, code, password);
    }

    @Test
    void selfEnrollmentCannotBlockVerifiedIdentitiesOrReplaceAnExistingCard() throws Exception {
        String client = "192.0.2.56", issue = "/account/sample-card-code";
        String id = ClinicSupport.testIdentity(28, "男"), number = "13100007206";
        var data = new HashMap<String, Object>(Map.of("name", "模拟云松", "idNumber", id, "age", 28, "gender", "男",
                "mobile", number));
        var signup = new HashMap<>(data);
        String password = UUID.randomUUID().toString();
        signup.putAll(Map.of("confirmed", true, "password", password, "simulated", true));
        signup.put("code", submitFrom(client, issue, null, data, 200).at("/list/code").asText());
        long sample = submitFrom(client, REGISTER, null, signup, 200).at("/list/card").asLong();
        for (var change : Map.of("mobile", "13100007207", "idNumber", ClinicSupport.testIdentity(28, "男")).entrySet()) {
            var duplicate = new HashMap<>(data);
            duplicate.put(change.getKey(), change.getValue());
            var duplicateProof = submitFrom(client, issue, null, duplicate, 200);
            duplicate.putAll(Map.of("confirmed", true, "password", password, "simulated", true,
                    "code", duplicateProof.at("/list/code").asText()));
            submitFrom(client, REGISTER, null, duplicate, 409);
        }
        data.putAll(Map.of("purpose", "register", "confirmed", true));
        String verifiedPassword = UUID.randomUUID().toString();
        signup.put("simulated", false);
        signup.put("password", verifiedPassword);
        signup.put("code", submit(ISSUE, login("R001", REG), data, 200).at("/list/code").asText());
        long verified = submitFrom(client, REGISTER, null, signup, 200).at("/list/card").asLong();
        assertThat(verified).isNotEqualTo(sample);
        for (String account : List.of(id, number)) {
            assertThat(login(account, verifiedPassword)).isNotBlank();
            submitFrom(client, "/login", null, Map.of("account", account, "password", password), 401);
        }
        assertThat(login(Long.toString(sample), password)).isNotBlank();
        signup.put("simulated", true);
        signup.put("name", "模拟新访客");
        data.put("name", "模拟新访客");
        signup.put("code", submitFrom(client, issue, null, data, 200).at("/list/code").asText());
        submitFrom(client, REGISTER, null, signup, 409);
    }

    @Test
    void anonymousPhoneCodeRoutesAreRetiredInHostedSampleMode() throws Exception {
        for (String purpose : List.of("reset", "register", "bind")) {
            mvc.perform(post("/api/account/phone/" + purpose + "-code").secure(true)
                            .header("X-Portal", "patient").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of("mobile", "13100007102"))))
                    .andExpect(status().isNotFound()).andExpect(header().doesNotExist("Set-Cookie"))
                    .andExpect(header().string(HSTS, "max-age=31536000"))
                    .andExpect(jsonPath("$.list.demoCode").doesNotExist())
                    .andExpect(jsonPath("$.list.code").doesNotExist());
        }
    }

    @Test
    void transportPolicyCoversDirectTlsTrustedProxyAndErrorsWithoutTrustingPublicHeaders() throws Exception {
        mvc.perform(get("/api/hello")).andExpect(status().isOk()).andExpect(header().doesNotExist(HSTS));
        for (String entrance : List.of("/patient", "/patient/", "/admin", "/workbench"))
            mvc.perform(get(entrance).secure(true)).andExpect(status().isOk())
                    .andExpect(header().string(HSTS, "max-age=31536000"))
                    .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/board").header("X-Forwarded-Proto", "https"))
                .andExpect(status().isUnauthorized()).andExpect(header().string(HSTS, "max-age=31536000"));
        mvc.perform(post("/api/login").header("X-Forwarded-Proto", "https").header("X-Portal", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("account", "ROOT", "password", ADMIN))))
                .andExpect(status().isOk()).andExpect(header().string(HSTS, "max-age=31536000"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Secure")));
        mvc.perform(post("/api/login").with(r -> { r.setRemoteAddr("192.0.2.42"); return r; })
                        .header("X-Forwarded-Proto", "https"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HSTS))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(get("/api/hello").header("X-Forwarded-Proto", "http"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HSTS));
    }
}

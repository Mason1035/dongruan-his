package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.http.MediaType;
import org.junit.jupiter.api.Test;
import java.util.Map;

class IdentityTest extends ClinicSupport {
    @Test
    void repeatedSignupIsRateLimitedForTheSameClient() throws Exception {
        for (int n = 0; n < 10; n++)
            expect("", "POST", "/account/register", Map.of("confirmed", false), 409);
        expect("", "POST", "/account/register", Map.of("confirmed", false), 429);
    }

    @Test
    void readReceiptTracksOnlyVisibleMessagesAndDoesNotRegress() throws Exception {
        String reg = role("REG");
        admit(reg, registration(2, today));
        admit(reg, registration(3, today));
        var messages = get(reg, "/board").path("messages");
        long newest = messages.get(0).get("id").asLong();
        post(reg, "/messages/read", Map.of("id", newest + 1000));
        assertThat(get(reg, "/board").get("read").asLong()).isLessThan(newest);
        post(reg, "/messages/read", Map.of("id", newest));
        post(reg, "/messages/read", Map.of("id", messages.get(1).get("id").asLong()));
        assertThat(get(reg, "/board").get("read").asLong()).isEqualTo(newest);
    }

    @Test
    void chartAndOrdersRequireAssignedDoctorEvenWithinSameDepartment() throws Exception {
        String reg = role("REG"), doctor = role("D001"), other = role("D007");
        String path = "/visits/" + admit(reg, registration(1, today)).at("/visit/id").asLong();
        for (var v : get(other, "/board").get("visits")) assertThat(v.get("doctorId").asInt()).isEqualTo(7);
        for (String url : new String[] {path, path + "/history"}) expect(other, "GET", url, null, 403);
        expect(other, "POST", path + "/transition", Map.of("action", "start"), 403);
        action(doctor, path + "/transition", "start");
        expect(other, "PUT", path + "/note", Map.of("complaint", "禁用"), 403);
        expect(other, "POST", path + "/diagnosis", Map.of("revision", 1), 403);
        expect(other, "POST", path + "/orders",
                Map.of("kind", "LAB", "itemId", 5, "quantity", 1, "requestKey", key()), 403);
        assertThat(get(doctor, path).path("receipts")).isEmpty();
        assertThat(get(doctor, path).path("events").toString()).contains("D001");
    }

    @Test
    void operatorsSeeAggregatesAndRootRevokesSessions() throws Exception {
        String manager = role("M001"), root = role("ROOT");
        assertThat(get(manager, "/board").get("visits")).isEmpty();
        assertThat(get(manager, "/admin/directory").has("staff")).isFalse();
        expect(manager, "GET", "/visits/1", null, 403);
        var staff = Map.of(
                "account", "Q321", "name", "员工测试", "role", "LAB", "enabled", true, "password", "Example-0202");
        expect(manager, "PUT", "/admin/staff", staff, 403);
        expect(root, "PUT", "/admin/staff", staff, 200);
        String user =
                post("", "/login", Map.of("account", "Q321", "password", "Example-0202")).get("token").asText();
        assertThat(get(user, "/board").at("/actor/unit").asText()).isEqualTo("检验科");
        expect(user, "GET", "/admin/directory", null, 403);
        expect(root, "PUT", "/admin/staff",
                Map.of("account", "Q321", "name", "员工测试", "role", "LAB", "enabled", false, "revision", 1),
                200);
        expect(user, "GET", "/board", null, 401);
        expect("", "POST", "/login", Map.of("account", "Q321", "password", "Example-0202"), 401);
        expect("", "POST", "/demo/ADMIN", Map.of(), 403);
    }

    @Test
    void passwordRotationAndRevocationRequireNewAuthorization() throws Exception {
        var created = post("", "/account/register",
                Map.of("idNumber", testIdentity(23, "女"), "name", "建卡测试", "age", 23, "gender", "女", "password", "Example-0101", "confirmed",
                        true));
        long id = created.get("card").asLong();
        String a =
                post("", "/login", Map.of("account", "" + id, "password", "Example-0101")).get("token").asText();
        String b = role("2");
        expect(b, "POST", "/account/switch", Map.of("card", id), 403);
        var grant = post(a, "/account/invite", Map.of());
        post(b, "/account/link", Map.of("code", grant.asText()));
        expect(b, "POST", "/account/link", Map.of("code", grant.asText()), 409);
        String member = post(b, "/account/switch", Map.of("card", id)).get("token").asText();
        assertThat(get(member, "/board").at("/profile/id").asLong()).isEqualTo(id);
        expect(b, "GET", "/board", null, 401);
        expect(member, "POST", "/account/invite", Map.of(), 403);
        expect(a, "DELETE", "/account/family/2?trustee=true", null, 200);
        expect(member, "GET", "/board", null, 401);
        String nextOwner = role("2");
        post(nextOwner, "/account/link", Map.of("code", post(a, "/account/invite", Map.of()).asText()));
        expect(member, "GET", "/board", null, 401);
        assertThat(created.has("code")).isFalse();
        assertThat(post(a, "/account/password", Map.of("original", "Example-0101", "password", "Example-0102"))
                .asBoolean()).isTrue();
        expect(a, "GET", "/board", null, 401);
        expect(nextOwner, "POST", "/account/switch", Map.of("card", id), 403);
        post("", "/login", Map.of("account", "" + id, "password", "Example-0102"));
    }

    @Test
    void browserRequiresBothCookieAndTabSelectorOnCorrectPortal() throws Exception {
        var body = json.writeValueAsBytes(Map.of("account", "D005", "password", "Demo-2026-D005"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/login")
                            .header("X-Portal", "admin")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                .andExpect(status().isForbidden());
        var res =
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/login")
                                    .header("X-Portal", "workbench")
                                    .secure(true)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        String selector = json.readTree(res.getContentAsByteArray()).at("/list/token").asText();
        var cookie = res.getCookie("dr_" + selector);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/board")
                            .header("X-Portal", "workbench")
                            .header("X-Session", selector))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/board")
                            .header("X-Portal", "patient")
                            .header("X-Session", selector)
                            .cookie(cookie))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/board")
                            .header("X-Portal", "workbench")
                            .header("X-Session", selector)
                            .cookie(cookie))
                .andExpect(status().isOk());
    }

    @Test
    void twoConcurrentCardSwitchesHaveOnlyOneSuccessor() throws Exception {
        String password = "Testing-" + key();
        var created = post("", "/account/register", Map.of("idNumber", testIdentity(32, "女"), "name","模拟切卡","age",32,
                "gender","女","password",password,"confirmed",true));
        String card = created.path("card").asText();
        String token = post("", "/login", Map.of("account",card,"password",password)).path("token").asText();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<Integer> operation = () -> {
            barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return run(token, "POST", "/account/switch", Map.of("card",Long.parseLong(card)))
                .getResponse().getStatus();
        };
        var tasks = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = tasks.submit(operation);
            var second = tasks.submit(operation);
            assertThat(java.util.List.of(first.get(),second.get())).containsExactlyInAnyOrder(200,401);
            expect(token, "GET", "/board", null, 401);
        } finally {
            tasks.shutdownNow();
        }
    }
}

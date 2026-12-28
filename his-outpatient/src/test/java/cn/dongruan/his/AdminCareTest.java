package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

class AdminCareTest extends ClinicSupport {
    @Test
    void reissueBindsTheOriginalCardAndRevokesAllDelegates() throws Exception {
        var fresh = post("", "/account/register",
                Map.of("idNumber", testIdentity(31, "男"), "name", "补卡测试", "age", 31, "gender", "男", "password", "Before-1900", "confirmed",
                        true));
        long id = fresh.path("card").asLong();
        var old = Map.of("account", "" + id, "password", "Before-1900");
        var owner = post("", "/login", old).path("token").asText();
        var trustee = role("2");
        post(trustee, "/account/link", Map.of("code", post(owner, "/account/invite", Map.of()).asText()));
        String delegated = post(trustee, "/account/switch", Map.of("card", id)).path("token").asText();
        var outstanding = post(owner, "/account/invite", Map.of()).asText();
        var root = role("ROOT");
        String path = "/account/reissue";
        var data = new HashMap<String, Object>(Map.of(
                "card", id, "name", "其他人", "reason", "恢复码遗失", "requestKey", key(), "confirmed", true));
        expect(role("M001"), "POST", path, data, 403);
        expect(role("REG"), "POST", path, data, 403);
        expect(root, "POST", path, data, 409);
        get(owner, "/board");
        data.put("name", "补卡测试");
        var response = post(root, path, data);
        assertThat(response.path("card").asLong()).isEqualTo(id);
        String code = response.path("code").asText();
        assertThat(code).isNotBlank().isNotEqualTo(fresh.path("code").asText());
        expect(root, "POST", path, data, 409);
        assertThat(get(root, "/admin/directory").path("audit").toString())
                .contains("补发就诊凭据")
                .doesNotContain(code);
        expect(owner, "GET", "/board", null, 401);
        expect(delegated, "GET", "/board", null, 401);
        var other = role("2");
        expect(other, "POST", "/account/switch", Map.of("card", id), 403);
        expect(other, "POST", "/account/link", Map.of("code", outstanding), 409);
        expect("", "POST", "/login", old, 401);
        var reset = new HashMap<String, Object>(
                Map.of("card", id, "password", "Updated-1900", "code", fresh.path("code").asText()));
        expect("", "POST", "/account/recover", reset, 403);
        reset.put("code", code);
        post("", "/account/recover", reset);
        expect("", "POST", "/account/recover", reset, 403);
        String updated = post("", "/login", Map.of("account", "" + id, "password", "Updated-1900"))
                                 .path("token")
                                 .asText();
        assertThat(get(updated, "/board").at("/profile/id").asLong()).isEqualTo(id);
    }

    @Test
    void templatesAreValidatedVersionedAndRestrictedByRole() throws Exception {
        String manager = role("M001"), doctor = role("D001"), root = role("ROOT"), patient = role("1");
        String path = "/admin/templates", title = "测试模板-" + key();
        var data = new HashMap<String, Object>(
                Map.of("title", title, "kind", "NOTE", "revision", 0, "enabled", true, "fields",
                        Map.of("complaint", "测试主诉", "diagnosis", "不应写入", "allergy", "不应写入")));
        expect(patient, "GET", "/templates", null, 403);
        expect(doctor, "GET", "/admin/template-drugs", null, 403);
        expect(doctor, "PUT", path, data, 403);
        expect(manager, "PUT", path, data, 200);
        var list = get(doctor, "/templates?kind=NOTE");
        assertThat(list.toString()).contains("测试主诉").doesNotContain("不应写入");
        data.put("id", list.get(0).get("id").asLong());
        data.put("revision", 1);
        data.put("enabled", false);
        expect(root, "PUT", path, data, 200);
        expect(manager, "PUT", path, data, 409);
        assertThat(get(doctor, "/templates").toString()).doesNotContain(title);
        assertThat(get(manager, "/templates").toString()).contains(title);
        var rx = new HashMap<String, Object>(Map.of(
                "drugId", get(manager, "/admin/template-drugs").get(0).get("id").asInt(), "quantity", 1));
        var prescription = Map.of("title", title, "kind", "RX", "fields", rx, "enabled", true);
        expect(manager, "PUT", path, prescription, 409);
        rx.put("usage", Map.of("route", "模拟", "dose", "一份", "frequency", "演示", "days", 2));
        expect(manager, "PUT", path, prescription, 200);
        assertThat(get(doctor, "/templates?kind=RX").toString()).contains(title);
        rx.put("quantity", 21);
        expect(manager, "PUT", path, prescription, 409);
    }
}

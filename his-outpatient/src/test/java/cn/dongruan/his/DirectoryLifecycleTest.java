package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class DirectoryLifecycleTest extends ClinicSupport {
    private void change(String user, String kind, int id, boolean disable, int revision, int status)
            throws Exception {
        expect(user, "PUT", "/admin/archive",
                Map.of("kind", kind, "id", id, "archived", disable, "revision", revision), status);
    }

    @Test
    void retiringClinicianKeepsHistoryButProtectsVisitsAndDepartment() throws Exception {
        String m = role("M001"), front = role("REG"), admin = role("ROOT");
        expect(m, "PUT", "/admin/department", Map.of("name", "周末专病门诊"), 200);
        int department = get(m, "/admin/directory")
                                 .path("departments")
                                 .findValuesAsText("id")
                                 .stream()
                                 .mapToInt(Integer::parseInt)
                                 .max()
                                 .orElseThrow();
        var draft = Map.of("name", "模拟医师甲", "department", department, "title", "主治医师", "room",
                "3F · 315", "fee", 1600);
        int doctor = expect(m, "PUT", "/admin/doctor", draft, 200).asInt();
        expect(admin, "PUT", "/admin/staff",
                Map.of("account", "DLIFE", "name", "模拟医师甲", "role", "DOCTOR", "doctorId", doctor,
                        "password", "Example-7294", "enabled", true, "revision", 0),
                200);
        change(front, "doctor", doctor, true, 0, 403);
        change(m, "department", department, true, 0, 409);
        var ticket = admit(front, registration(doctor, today.plusDays(1)));
        var patient = loginPatient(ticket);
        change(m, "doctor", doctor, true, 0, 409);
        action(front, "/visits/" + ticket.at("/visit/id").asLong() + "/transition", "cancel");
        change(m, "doctor", doctor, true, 0, 200);
        change(m, "department", department, true, 0, 200);
        change(m, "doctor", doctor, false, 1, 409);
        expect(m, "PUT", "/admin/doctor", draft, 409);
        assertThat(get(patient, "/appointments/week").toString()).doesNotContain("模拟医师甲");
        assertThat(get(patient, "/board").path("pastDoctors").toString()).contains("模拟医师甲");
        assertThat(get(role("1"), "/board").path("pastDoctors").toString()).doesNotContain("模拟医师甲");
        expect(front, "POST", "/payments", signup(registration(doctor, today.plusDays(1))), 404);
        change(m, "department", department, false, 1, 200);
        change(m, "doctor", doctor, false, 1, 200);
        assertThat(get(patient, "/appointments/week").toString()).contains("模拟医师甲");
        change(m, "doctor", doctor, true, 0, 409);
        assertThat(get(admin, "/admin/directory").path("audit").toString())
                .contains("恢复出诊医生", "停用科室");
    }

    @Test
    void retiringChargeCannotStrandOrdersOrEraseResults() throws Exception {
        String m = role("M001"), doctor = role("DOCTOR"), reg = role("REG");
        String name = "模拟专项检验";
        expect(m, "PUT", "/admin/service",
                Map.of("name", name, "kind", "LAB", "price", 1650, "destination", "检验区"), 200);
        int id = get(doctor, "/board")
                         .path("services")
                         .findValuesAsText("id")
                         .stream()
                         .mapToInt(Integer::parseInt)
                         .max()
                         .orElseThrow();
        var t = admit(reg, registration(2, today));
        String p = loginPatient(t), path = "/visits/" + t.at("/visit/id").asLong();
        change(p, "service", id, true, 0, 403);
        change(m, "other", id, true, 0, 400);
        action(doctor, path + "/transition", "start");
        expect(doctor, "PUT", path + "/note", Map.of("complaint", "模拟", "revision", 0), 200);
        String line = order(doctor, path, "LAB", id);
        change(m, "service", id, true, 0, 409);
        charge(p, line, "WECHAT");
        change(m, "service", id, true, 0, 409);
        post(role("LAB"), line, Map.of("action", "report", "text", "模拟已完成"));
        change(m, "service", id, true, 0, 200);
        assertThat(get(doctor, "/board").get("services").toString()).doesNotContain(name);
        assertThat(get(m, "/admin/directory").get("services").toString()).contains(name);
        assertThat(get(p, path).get("orders").toString()).contains(name, "模拟已完成");
        expect(doctor, "POST", path + "/orders",
                Map.of("kind", "LAB", "itemId", id, "quantity", 1, "requestKey", key()), 400);
        change(m, "service", id, false, 1, 200);
        assertThat(get(doctor, "/board").get("services").toString()).contains(name);
    }
}

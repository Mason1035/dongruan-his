package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(
        properties =
                {"spring.datasource.url=jdbc:h2:mem:clinicTest;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                        "spring.sql.init.mode=always", "server.address=127.0.0.1",
                        "his.api-key=", "his.demo=true", "his.sample=true"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
abstract class ClinicSupport {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    final LocalDate today = LocalDate.now();

    // The Spring context is shared. Each scenario has its own client, while all
    // requests in a scenario share a real rate-limit bucket.
    private static final AtomicInteger CLIENTS = new AtomicInteger();
    private final String clientAddress = "2001:db8::" + Integer.toHexString(CLIENTS.incrementAndGet());

    String key() {
        return UUID.randomUUID().toString();
    }

    MvcResult run(String token, String method, String path, Object data) throws Exception {
        var req = request(HttpMethod.valueOf(method), "/api" + path).secure(true).header("X-Session", token).with(r -> {
            r.setRemoteAddr(clientAddress);
            return r;
        });
        if (data != null)
            req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data));
        return mvc.perform(req).andExpect(header().string("Cache-Control", "no-store")).andReturn();
    }

    JsonNode expect(String token, String method, String path, Object data, int code) throws Exception {
        var response = run(token, method, path, data).getResponse();
        var root = json.readTree(response.getContentAsByteArray());
        assertThat(response.getStatus()).as("%s %s %s", method, path, root.path("msg")).isEqualTo(code);
        assertThat(root.path("status").asInt()).isEqualTo(code);
        return root.get("list");
    }

    @Autowired WindowCodes windowCodes;
    @Autowired PatientIdentity identity;

    // Fixtures use a trusted issuer. Window permissions and field matching have dedicated HTTP tests.
    Map<String, Object> verifiedRegistration(Map<String, ?> data) {
        var copy = new java.util.HashMap<String, Object>(data);
        var digest = identity.fingerprint((String) data.get("idNumber"), (Integer) data.get("age"),
                (String) data.get("gender"));
        var approval = WindowCodes.Target.registration(digest, (String) data.get("name"), "");
        copy.put("code", windowCodes.issue(approval).code());
        return copy;
    }

    JsonNode registerPatient(Map<String, ?> data) throws Exception {
        return post("", "/account/register", verifiedRegistration(data));
    }

    JsonNode post(String token, String path, Object data) throws Exception {
        return expect(token, "POST", path, data, 200);
    }

    JsonNode get(String token, String path) throws Exception {
        return expect(token, "GET", path, null, 200);
    }

    String role(String name) throws Exception {
        String account = switch(name) {
            case "ADMIN", "root" -> "ROOT";
            case "REG" -> "R001";
            case "DOCTOR" -> "D002";
            case "CHECK" -> "C001";
            case "LAB" -> "L001";
            case "TREAT" -> "T001";
            case "PHARMACY" -> "P001";
            case "PATIENT" -> "1";
            default -> name;
        };
        String pass = account.matches("[0-9]+") ? "Sample-2026-"+account : "Demo-2026-"+account;
        return post("", "/login",Map.of("account",account,"password",pass)).path("token").asText();
    }

    // Non-assigned district for isolated tests. Never use a person's real identity.
    private static final AtomicInteger TEST_CARDS = new AtomicInteger();
    static String testIdentity(int age, String gender) {
        int n = TEST_CARDS.incrementAndGet();
        String stem = "519999" + LocalDate.now().minusYears(age).withDayOfYear(1)
            .plusDays(n / 499).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            + String.format(java.util.Locale.ROOT, "%03d", 2*(n%499+1) - ("男".equals(gender) ? 1 : 0));
        return checkedId(stem);
    }

    static String checkedId(String stem) {
        int digit = 0;
        for (char c : stem.toCharArray()) digit = (digit*2 + c-'0')%11;
        return stem + "10X98765432".charAt(digit*2 % 11);
    }

    Map<String, Object> registration(int doc, LocalDate date) {
        return Map.of("doctorId", doc, "day", date, "gender", "女", "age", 26, "realName", "模拟苏南",
                "idNumber", testIdentity(26, "女"), "requestKey", key());
    }

    // Limit buckets are keyed by account. Use an actual fresh card instead of sharing the global demo account.
    String newTestPatient() throws Exception {
        String pass = "Test-Only-" + key().substring(0, 12);
        var card = registerPatient(Map.of("name", "教学问答", "age", 26, "gender", "女",
                "idNumber", testIdentity(26, "女"), "confirmed", true, "password", pass));
        return post("", "/login", Map.of("account", card.path("card").asText(), "password", pass))
                .path("token").asText();
    }

    String loginPatient(JsonNode ticket) throws Exception {
        String pin = ticket.path("code").asText();
        assertThat(pin).matches("[0-9]{8}");
        return post("", "/login", Map.of("account", ticket.at("/visit/patientId").asText(), "password", pin))
                .path("token")
                .asText();
    }

    String order(String doctor, String path, String kind, int item) throws Exception {
        var body = new java.util.HashMap<String,Object>(Map.of("kind", kind, "itemId", item, "quantity", 2, "instruction", "仅医务测试",
                "requestKey", key()));
        if ("RX".equals(kind)) {
            body.put("usage", Map.of("route","教学途径","dose","仅供演练","frequency","模拟","days",2));
            body.put("reviewed",true);
            var detail = get(doctor, path);
            body.put("noteRevision",detail.at("/note/revision").asInt());
            body.put("duplicateReviewed",true);
        }
        post(doctor, path + "/orders", body);
        expect(doctor, "POST", path + "/orders", body, 409);
        return path + "/orders/" + get(doctor, path).at("/orders/0/id").asLong();
    }

    void readyRx(String pharmacy, String path) throws Exception {
        for (String next : new String[]{"reviewRx", "prepareRx", "checkRx"}) action(pharmacy, path, next);
    }

    void dispenseRx(String pharmacy, String path) throws Exception {
        readyRx(pharmacy, path);
        action(pharmacy, path, "dispense");
    }

    void action(String token, String path, String command) throws Exception {
        post(token, path, Map.of("action", command));
    }


    Map<String, Object> signup(Map<String, Object> draft) {
        return Map.of("channel", "WECHAT", "requestKey", draft.get("requestKey"), "registration", draft);
    }

    String checkout(String token, Object request) throws Exception {
        return "/payments/" + post(token, "/payments", request).at("/trade/tradeNo").asText();
    }

    JsonNode pay(String token, String payment) throws Exception {
        var result = post(token, payment + "/simulate", Map.of("result", "SUCCESS"));
        assertThat(result.at("/trade/payState").asText()).as(result.toString()).isEqualTo("SUCCESS");
        return result;
    }

    JsonNode admit(String token, Map<String, Object> draft) throws Exception {
        String payment = checkout(token, signup(draft));
        pay(token, payment);
        return post(token, payment + "/ticket", Map.of());
    }

    Map<String, Object> bill(String line, String channel) {
        var parts = line.split("/");
        return Map.of("channel", channel, "requestKey", key(), "registerId", Long.valueOf(parts[2]),
                "orderId", Long.valueOf(parts[4]));
    }

    void charge(String token, String line, String channel) throws Exception {
        pay(token, checkout(token, bill(line, channel)));
    }
}

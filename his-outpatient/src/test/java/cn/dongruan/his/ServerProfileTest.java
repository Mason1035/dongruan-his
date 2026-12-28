package cn.dongruan.his;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Tests server policy with a disposable H2 datasource. Never connects to a configured server. */
@SpringBootTest(
        properties =
                {"spring.datasource.url=jdbc:h2:mem:serverTest;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                        "spring.datasource.username=sa", "spring.datasource.password=",
                        "spring.sql.init.mode=always", "his.sample=false", "his.api-key=", "his.demo=false"})
@ActiveProfiles("mysql")
@AutoConfigureMockMvc
class ServerProfileTest {
    static final String password = UUID.randomUUID().toString();
    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry properties) {
        properties.add("HIS_ADMIN_PASSWORD", () -> password);
        properties.add("HIS_CHECK_PASSWORD", () -> "");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void cleanDatabaseAndExplicitLogin() throws Exception {
        mvc.perform(get("/api/hello"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list.application").value("dongruan-his"))
                .andExpect(jsonPath("$.list.demo").value(false))
                .andExpect(jsonPath("$.list.sample").value(false));
        mvc.perform(post("/api/demo/ADMIN")).andExpect(status().isForbidden());
        mvc.perform(get("/api/board")).andExpect(status().isUnauthorized());
        mvc.perform(
                   post("/api/login")
                           .contentType(MediaType.APPLICATION_JSON)
                           .content(json.writeValueAsBytes(Map.of("account", "CHECK", "password", password))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("account", "root", "password", password))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list.actor.role").value("ADMIN"));
        var response = mvc.perform(post("/api/login")
                                           .contentType(MediaType.APPLICATION_JSON)
                                           .content(json.writeValueAsBytes(
                                                   Map.of("account", "ADMIN", "password", password))))
                               .andExpect(status().isOk())
                               .andReturn()
                               .getResponse();
        String token = json.readTree(response.getContentAsByteArray()).at("/list/token").asText();
        mvc.perform(get("/api/board").header("X-Session", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.list.doctors.length()").value(8))
                .andExpect(jsonPath("$.list.visits").isEmpty())
                .andExpect(jsonPath("$.list.orders").isEmpty())
                .andExpect(jsonPath("$.list.drugs[0].quantity").value(0));
        mvc.perform(post("/api/logout").header("X-Session", token)).andExpect(status().isOk());
        mvc.perform(get("/api/board").header("X-Session", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void apiSchemaDisabledByDefaultOnServer() throws Exception {
        mvc.perform(get("/api/openapi")).andExpect(status().isNotFound());
    }
    @Test
    void prohibitAccidentalPublicDemoEvenWithAnExplicitFlag() {
        var env = new MockEnvironment()
                          .withProperty("spring.datasource.url", "jdbc:h2:mem:test")
                          .withProperty("server.address", "0.0.0.0");
        env.setActiveProfiles("local");
        assertThatThrownBy(() -> new Access(env, true, true, ""))
                .isInstanceOf(IllegalArgumentException.class);
        env.setProperty("server.address", "127.0.0.1");
        env.setActiveProfiles("mysql");
        assertThatThrownBy(() -> new Access(env, true, true, password))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Access(env, false, false, ""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

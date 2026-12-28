package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;

class SessionPersistenceTest extends ClinicSupport {
    @Autowired JdbcTemplate db;

    @Test
    void reopensSessionsFromOnlyDigestAndCurrentDatabaseState() throws Exception {
        var key = role("D008");
        var fresh = new LoginSessions(db);
        var session = fresh.read(key, "");
        assertThat(session.actor().account()).isEqualTo("D008");
        assertThat(session.id()).hasSize(64).isNotEqualTo(key);
        assertThat(fresh.read(key, "workbench")).isNull();
        assertThat(fresh.read(session.id(), "")).isNull();
        assertThat(fresh.active(session)).isTrue();
        db.update("UPDATE login_session SET expires_second=? WHERE session_key=?",
                Instant.now().minusSeconds(15).getEpochSecond(), session.id());
        assertThat(fresh.active(session)).isFalse();
        expect(key, "GET", "/board", null, 401);
        fresh.expire(Instant.now());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM login_session WHERE session_key=?", Integer.class,
                           session.id()))
                .isZero();
    }

    @Test
    void readOnlyApiDescriptionDocumentsBrowserSessionAndSimulation() throws Exception {
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                           "/api/openapi"))
                               .andExpect(status().isOk())
                               .andReturn()
                               .getResponse();
        var spec = json.readTree(response.getContentAsByteArray());
        assertThat(spec.path("info").path("title").asText()).contains("东软云医疗");
        var paths = spec.path("paths");
        assertThat(paths.path("/api/board").toString()).contains("X-Portal", "X-Session");
        assertThat(paths.has("/api/appointments/week")).isTrue();
        assertThat(paths.has("/api/payments")).isTrue();
        assertThat(paths.path("/api/simulator/submit").toString()).doesNotContain("X-Session");
        assertThat(paths.has("/api/demo/{role}")).isFalse();
    }
}
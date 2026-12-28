package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Anonymous counts only. No user message, literal answer, card or persistent user identifier. */
@Service
final class AssistantSignals {
    record Vote(String ticket, Boolean useful, String reason) {}
    record Bucket(String topic, String outcome, long questions, long helpful, long unclear,
                  long incomplete, long unrelated, long other, long elapsedMs) {}
    record Model(String name, long calls, long adopted, long elapsedMs) {}
    record Overview(LocalDate first, LocalDate last, List<Bucket> buckets, List<Model> models) {}
    private static final Set<String> REASONS = Set.of("UNCLEAR", "INCOMPLETE", "UNRELATED", "OTHER");
    private final JdbcTemplate db;

    AssistantSignals(JdbcTemplate db) { this.db = db; }

    private static String receipt(Access.Session session, String ticket) {
        return LoginSessions.digest(session.id() + "/" + session.actor().patientId() + "/" + ticket);
    }

    // Only allow-listed service topics are stored, even when the question includes personal details.
    private static String topic(String question) {
        if (has(question, "候补", "停诊", "挂号", "预约", "改約", "改约", "退号", "号源")) return "挂号与改约";
        if (has(question, "报到", "签到", "候诊", "叫号", "过号", "排队", "迟到")) return "报到候诊";
        if (has(question, "处方", "药", "审方")) return "处方取药";
        if (has(question, "退款", "钱", "付款", "费", "支付", "收费")) return "缴费退款";
        if (has(question, "报告", "回诊", "结果", "复诊", "病历")) return "报告回诊";
        if (has(question, "检查", "检验", "化验", "处置", "拍片", "抽血")) return "检查检验";
        if (has(question, "账号", "登录", "家人", "授权", "卡", "密码")) return "账号与代办";
        if (has(question, "楼", "地图", "电梯", "走", "找路")) return "院内导览";
        return "其他服务";
    }

    private static boolean has(String question, String... keys) {
        for (String key : keys) if (question.contains(key)) return true;
        return false;
    }

    static int duration(long since) {
        return (int)Math.max(0, Math.min(Integer.MAX_VALUE, (System.nanoTime() - since) / 1_000_000L));
    }

    String register(Access.Session session, String question, HelpDesk.Reply reply, long since,
                    ManualWriter.Attempt attempt) {
        // Medical and emergency signposts do not solicit feedback or appear in the analytics.
        if (reply.mode().contains("健康") || Set.of("急诊提示", "范围提示").contains(reply.mode())) return null;
        String outcome = !reply.references().isEmpty() ? "HIT"
                : Set.of("知识库未命中", "院内服务未命中").contains(reply.mode()) ? "MISS" : "DIRECTORY";
        String ticket = UUID.randomUUID().toString();
        try {
            db.update("""
                INSERT INTO assistant_metric(receipt,created_at,topic,outcome,elapsed_ms,model_id,model_ms,model_used)
                VALUES(?,?,?,?,?,?,?,?)
                """, receipt(session, ticket), LocalDateTime.now(), topic(question), outcome, duration(since),
                attempt.model, attempt.elapsedMs, "DeepSeek · 服务手册".equals(reply.mode()) ? 1 : 0);
            return ticket;
        } catch (DataAccessException unavailable) {
            // A reporting failure must not erase a useful answer.
            return null;
        }
    }

    void vote(Access.Session session, Vote input) {
        if (input.ticket() == null || !input.ticket().matches("[a-f0-9-]{36}") || input.useful() == null
                || (input.useful() ? input.reason() != null : input.reason() == null || !REASONS.contains(input.reason())))
            throw new Fault(400, "请检查反馈选项");
        check(db.update("""
            UPDATE assistant_metric SET feedback=?,reason=? WHERE receipt=? AND feedback IS NULL AND created_at>=?
            """, input.useful() ? 1 : 0, input.reason(), receipt(session, input.ticket()),
                LocalDateTime.now().minusMinutes(30)) == 1, "反馈已提交或已失效");
    }

    Overview overview(int days) {
        if (!Set.of(1, 7, 30, 90).contains(days)) throw new Fault(400, "请选择今天、近 7 天、30 天或 90 天");
        LocalDate end = LocalDate.now(), first = end.minusDays(days - 1);
        var rows = db.query("""
            SELECT topic,outcome,COUNT(*),COUNT(CASE WHEN feedback=1 THEN 1 END),
                COUNT(CASE WHEN reason='UNCLEAR' THEN 1 END), COUNT(CASE WHEN reason='INCOMPLETE' THEN 1 END),
                COUNT(CASE WHEN reason='UNRELATED' THEN 1 END), COUNT(CASE WHEN reason='OTHER' THEN 1 END),
                SUM(elapsed_ms)
            FROM assistant_metric WHERE created_at>=? AND created_at<? GROUP BY topic,outcome ORDER BY topic,outcome
            """, (r,i)-> new Bucket(r.getString(1),r.getString(2),r.getLong(3),r.getLong(4),
                r.getLong(5),r.getLong(6),r.getLong(7),r.getLong(8),r.getLong(9)),
                first.atStartOfDay(), end.plusDays(1).atStartOfDay());
        var models = db.query("""
            SELECT model_id,COUNT(*),SUM(model_used),SUM(model_ms) FROM assistant_metric
            WHERE created_at>=? AND created_at<? AND model_id IS NOT NULL GROUP BY model_id ORDER BY model_id
            """, (r,i) -> new Model(r.getString(1),r.getLong(2),r.getLong(3),r.getLong(4)),
                first.atStartOfDay(), end.plusDays(1).atStartOfDay());
        return new Overview(first, end, rows, models);
    }
}

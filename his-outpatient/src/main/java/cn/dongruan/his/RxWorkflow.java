package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.CareMapper;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prescription work is subordinate to one existing visit and order. The ledger and
 * stock still use order_state, so a physical issue is never confused with review.
 * Writes run inside VisitService, with the visit (then order) already locked.
 */
@Service
public class RxWorkflow {
    private final CareMapper care;
    private final JdbcTemplate db;

    RxWorkflow(CareMapper care, JdbcTemplate db) {
        this.care = care;
        this.db = db;
    }

    static boolean outstanding(Item o) {
        return "RX".equals(o.kind) && "REFUNDED".equals(o.orderState) && o.document != null
                && "REJECTED".equals(o.document.decision())
                && !"REPLACED".equals(o.rxStage) && !"CLOSED".equals(o.rxStage);
    }

    static boolean refundable(Item o) {
        return !"RX".equals(o.kind) || o.rxStage == null || "REVIEW".equals(o.rxStage);
    }

    void validate(long visitId, Note note, NewOrder req) {
        check(req.usage() != null, "请完整填写用法、单次用量、使用频次和天数");
        check(req.reviewed() && Objects.equals(req.noteRevision(), note.revision()),
                "请核对最新病历、过敏情况及用法用量");
        var items = care.items(visitId);
        if (req.replacesId() == null) {
            check(items.stream().noneMatch(RxWorkflow::outstanding), "本次有驳回待处理，请关联原方重开或注明不重开的原因");
        } else {
            check(items.stream().anyMatch(o -> o.id == req.replacesId() && outstanding(o)),
                    "只能关联本次就诊中尚未处理的驳回处方");
        }
        check(req.duplicateReviewed() || items.stream().noneMatch(o -> "RX".equals(o.kind)
                        && o.itemId == req.itemId() && Set.of("PAID", "UNPAID", "DONE").contains(o.orderState)),
                "本次已有同品规处方，须单独核对后开立");
    }

    private void log(long id, String stage, Actor actor) {
        db.update("INSERT INTO rx_step_event(order_id,stage,actor,recorded_at) VALUES(?,?,?,?)",
                id, stage, actor.signature(), LocalDateTime.now());
    }

    void issue(Actor actor, Item o, NewOrder req) {
        db.update("INSERT INTO rx_step(order_id,rx_stage,replaces_id,note_revision) VALUES(?,'ISSUED',?,?)",
                o.id, req.replacesId(), req.noteRevision());
        log(o.id, "ISSUED", actor);
        if (req.replacesId() == null) return;
        Item old = found(care.lock(req.replacesId()));
        check(old.registerId == o.registerId && outstanding(old), "驳回处方已更新，请刷新后核对");
        step(actor, old, "REPLACED");
        db.update("UPDATE rx_step SET replaced_by_id=? WHERE order_id=?", o.id, old.id);
    }

    void close(Actor actor, Item o, String explanation) {
        check(outstanding(o), "该驳回处方无需处理或已有处理结果");
        String reason = required(explanation, 120, "不重开原因");
        step(actor, o, "CLOSED");
        db.update("UPDATE rx_step SET resolution=? WHERE order_id=?", reason, o.id);
    }

    // Historical orders may not have a row. Never invent who performed old steps.
    void step(Actor actor, Item o, String next) {
        if (o.rxStage == null)
            db.update("INSERT INTO rx_step(order_id,rx_stage) VALUES(?,?)", o.id, next);
        else
            check(db.update("UPDATE rx_step SET rx_stage=? WHERE order_id=? AND rx_stage=?",
                          next, o.id, o.rxStage) == 1, "处方流程已更新，请刷新后核对");
        log(o.id, next, actor);
    }

    String advance(Actor actor, Item o, Note note, String action) {
        check("RX".equals(o.kind) && "PAID".equals(o.orderState), "处方须已付款且未发药");
        check(o.document != null && o.document.usage() != null, "原方用法用量不完整，请驳回并联系医生核对");
        VisitService.validateUsage(o.document.usage());
        check(note != null && note.confirmedAt() != null, "请医生确认诊断后再处理处方");
        Integer issueRevision = db.query("SELECT note_revision FROM rx_step WHERE order_id=?",
                rs -> rs.next() ? rs.getObject(1, Integer.class) : null, o.id);
        check(issueRevision == null || issueRevision == note.revision(), "病历已更新，请联系医生核对原方");
        String previous = o.rxStage == null ? "REVIEW" : o.rxStage;
        String expected, next, label;
        switch (action) {
            case "reviewRx" -> { expected = "REVIEW"; next = "PREPARING"; label = "审方通过"; }
            case "prepareRx" -> { expected = "PREPARING"; next = "CHECKING"; label = "调配完成"; }
            case "checkRx" -> { expected = "CHECKING"; next = "READY"; label = "复核通过，请凭就诊凭证取药"; }
            case "dispense" -> { expected = "READY"; next = "DISPENSED"; label = "发药"; }
            default -> throw new Fault(400, "不支持的药房操作");
        }
        check(expected.equals(previous), "请依次完成审方、调配、复核，再发药。请刷新后核对");
        step(actor, o, next);
        return label;
    }

    public record Trace(String stage, String actor, LocalDateTime at) {}

    @Transactional(readOnly = true)
    public List<Trace> trace(Actor actor, long visitId, long id) {
        actor.require(PHARMACY);
        Item o = found(care.get(id));
        check(o.registerId == visitId && "RX".equals(o.kind), "请选择本次处方");
        return db.query("""
                SELECT stage,actor,recorded_at FROM rx_step_event WHERE order_id=?
                ORDER BY recorded_at,stage
                """, (r, n) -> new Trace(r.getString(1),r.getString(2),r.getTimestamp(3).toLocalDateTime()), id);
    }
}

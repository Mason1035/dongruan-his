package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.DOCTOR;
import cn.dongruan.his.common.*;
import cn.dongruan.his.common.ClinicalMapper.Draft;
import java.time.LocalDateTime;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VisitDrafts {
    private final RegisterMapper visits;
    private final MedicalRecordMapper charts;
    private final CareMapper care;
    private final ClinicalMapper drafts;
    private static final String CONFLICT = "草稿已有新版本，请重新载入并核对";
    private static final String CHART_CHANGED = "病历已有新版本，请比对后清除旧草稿";

    VisitDrafts(RegisterMapper visits, MedicalRecordMapper charts, CareMapper care, ClinicalMapper drafts) {
        this.visits = visits;
        this.charts = charts;
        this.care = care;
        this.drafts = drafts;
    }

    private int version(Note note) {
        return note == null ? 0 : note.revision();
    }

    private Draft empty(int revision, int base) {
        return new Draft(revision, base, null, null, null, null, null, LocalDateTime.now(), null);
    }

    Draft forDetail(Actor a, Visit visit, Note note) {
        a.require(DOCTOR);
        a.checkVisit(visit);
        check("IN_VISIT".equals(visit.visitState), "仅接诊中的就诊可以使用草稿");
        Draft d = drafts.draft(visit.id, a.account());
        return d == null ? empty(0, version(note)) : d;
    }

    @Transactional(readOnly = true)
    public Draft draft(Actor a, long id) {
        a.require(DOCTOR);
        Visit v = found(visits.get(id));
        a.checkVisit(v);
        return forDetail(a, v, charts.note(id));
    }

    private Draft write(Actor a, long id, Draft next) {
        if (next.revision() == 1)
            drafts.addDraft(id, a.account(), next);
        else
            check(drafts.updateDraft(id, a.account(), next) == 1, CONFLICT);
        drafts.putDraftFields(id, a.account(), next);
        return next;
    }

    // Every edit and the corresponding formal save use the same visit lock.
    @Transactional
    public Draft saveDraft(Actor a, long id, Draft input) {
        a.require(DOCTOR);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        Note note = charts.note(id);
        Draft current = forDetail(a, v, note);
        check(input.revision() == current.revision() && current.revision() < Integer.MAX_VALUE, CONFLICT);
        check(input.baseRevision() == version(note)
                && (current.complaint() == null || current.baseRevision() == version(note)), CHART_CHANGED);
        editable(id, note);
        return write(a, id, new Draft(current.revision() + 1, input.baseRevision(),
                clean(input.complaint(), 500, "主诉"), clean(input.history(), 1000, "现病史"),
                clean(input.allergy(), 250, "过敏史"), clean(input.diagnosis(), 500, "诊断"),
                clean(input.advice(), 1000, "处理意见"), LocalDateTime.now(),
                input.details() == null ? null : input.details().normalized(false)));
    }

    @Transactional
    public Draft clearDraft(Actor a, long id, int revision) {
        a.require(DOCTOR);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        Note note = charts.note(id);
        Draft current = forDetail(a, v, note);
        check(revision == current.revision() && revision < Integer.MAX_VALUE, CONFLICT);
        return write(a, id, empty(revision + 1, version(note)));
    }

    private void editable(long id, Note saved) {
        // A 1.0 visit may have prescriptions without a prior diagnosis confirmation.
        if (saved != null && saved.confirmedAt() != null)
            check(care.items(id).stream().noneMatch(o -> "RX".equals(o.kind)
                                    && Set.of("UNPAID", "PAID", "DONE").contains(o.orderState)),
                    "仍有有效处方，请先作废、退费或退药再修改病历");
    }

    void commit(Actor a, Visit v, int base, Integer expected) {
        Note note = charts.note(v.id);
        Draft d = forDetail(a, v, note);
        check(base == version(note), CHART_CHANGED);
        check(expected == null ? d.complaint() == null : expected == d.revision(), CONFLICT);
        editable(v.id, note);
        if (d.complaint() != null) {
            check(d.baseRevision() == base && d.revision() < Integer.MAX_VALUE, CHART_CHANGED);
            write(a, v.id, empty(d.revision() + 1, base + 1));
        }
    }

    void requireSaved(Actor a, long id) {
        Draft d = drafts.draft(id, a.account());
        check(d == null || d.complaint() == null, "病历存在草稿，请先保存病历或清除草稿");
    }

    void finish(Actor a, long id) {
        requireSaved(a, id);
        drafts.clearDraftFields(id);
        drafts.finishDrafts(id);
    }
}

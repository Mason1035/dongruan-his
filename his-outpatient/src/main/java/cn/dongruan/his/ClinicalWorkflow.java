package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.CareMapper;
import cn.dongruan.his.common.RegisterMapper;
import cn.dongruan.his.common.AuditMapper;
import cn.dongruan.his.common.ClinicalMapper;
import cn.dongruan.his.common.ClinicalMapper.Task;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClinicalWorkflow {
    private final ClinicalMapper tasks;
    private final CareMapper care;

    private final ExamResources resources;
    private final RegisterMapper visits;
    private final AuditMapper audit;

    ClinicalWorkflow(ClinicalMapper tasks, CareMapper care, ExamResources resources, RegisterMapper visits, AuditMapper audit) {
        this.resources = resources;
        this.visits = visits;
        this.audit = audit;
        this.tasks = tasks;
        this.care = care;
    }

    public record Step(String action, Integer revision, LocalDateTime appointmentAt, String barcode,
            String sampleType, String text, String imageCode, List<Reading> readings,
            String device, Integer deviceRevision) {}
    public record Reservation(long patientId, Integer revision, LocalDateTime appointmentAt,
            String device, Integer deviceRevision) {}
    record Result(String label, String report, List<Reading> readings, String author, String reviewer) {}

    private static final Set<String> IMAGES = Set.of("RINGS", "GRID", "WEDGE");
    private static final Set<String> SAMPLES = Set.of("模拟全血", "模拟尿液", "模拟拭子", "其他模拟标本");
    private static final String STALE = "执行进度已更新，请重新载入并核对";

    private static boolean refundable(Task task) {
        return task == null || "SCHEDULED".equals(task.stage) || "BARCODED".equals(task.stage);
    }

    // Called only with the already scoped orders of the current board, detail or carry-over list.
    void attach(Actor actor, List<Item> items) {
        Map<Long, Item> byOrder = new HashMap<>();
        for (Item o : items) {
            o.refundable = "PAID".equals(o.orderState);
            if (!"RX".equals(o.kind) && Set.of("PAID", "DONE", "REFUNDED").contains(o.orderState))
                byOrder.put(o.id, o);
        }
        List<Long> ids = new ArrayList<>(byOrder.keySet());
        for (int n = 0; n < ids.size(); n += 500) {
            for (Task t : tasks.progress(ids.subList(n, Math.min(n + 500, ids.size())))) {
                Item o = byOrder.get(t.orderId);
                o.refundable = o.refundable && refundable(t);
                if (actor.role() == REG) continue;
                o.progress = new ClinicalProgress(t.stage, t.revision, t.appointmentAt, t.barcode, t.sampleType,
                        t.imageCode, t.reviewer, t.startedAt, t.recordedAt, t.updatedAt, o.refundable,
                        t.deviceCode, t.deviceName, t.roomName, t.briefing, t.endsAt, t.checkedAt, t.calledAt);
            }
        }
    }

    static void authorize(Actor actor, Item o) {
        actor.require(CHECK, LAB, TREAT);
        check(!"RX".equals(o.kind), "请选择医技项目");
        actor.require(Role.valueOf(o.kind));
    }

    @Transactional(readOnly = true)
    public Task inspect(Actor actor, long visitId, long id) {
        actor.require(CHECK, LAB, TREAT);
        Item o = found(care.get(id));
        authorize(actor, o);
        check(o.registerId == visitId, "项目与就诊记录不匹配");
        check("PAID".equals(o.orderState), "该项目已处理或尚未缴费，请刷新列表");
        Task t = tasks.task(id);
        if (t == null) {
            t = new Task();
            t.orderId = id;
            t.stage = "READY";
        }
        return t;
    }

    // All mutations run inside VisitService's transaction after locking register -> care_order.
    void requireAcknowledged(long id) {
        check(tasks.pendingAlert(id)==0,"请先到诊室的医技提醒签收并记录处理结果");
    }

    void requireQuick(long id) {
        check(tasks.lockTask(id) == null, "该项目已分步执行，请在执行流程中继续");
    }

    void cancelForRefund(long id) {
        Task t = tasks.lockTask(id);
        check(refundable(t), "项目已开始执行，不能退费");
        if (t != null) {
            if ("SCHEDULED".equals(t.stage)) resources.release(id);
            persist(t, "CANCELLED", LocalDateTime.now());
        }
    }

    private void persist(Task t, String stage, LocalDateTime now) {
        t.stage = stage;
        t.updatedAt = now;
        t.revision++;
        if (t.revision == 1)
            tasks.addTask(t);
        else
            check(tasks.updateTask(t) == 1, STALE);
    }

    private void record(Task t, Actor a, LocalDateTime now) {
        t.recordedBy = a.signature();
        t.authorAccount = a.account();
        t.recordedAt = now;
    }

    private void expect(Item o, Task t, String kind, String... stages) {
        check(kind.equals(o.kind) && List.of(stages).contains(t.stage), "请按当前项目的执行步骤操作");
    }

    // Patients can only choose a future time on a paid order belonging to their active card.
    @Transactional
    public void reserve(Actor a, long visit, long line, Reservation r) {
        if (a.role()!=PATIENT) throw new Fault(403,"请使用当前就诊卡预约");
        var v = found(visits.lock(visit));
        a.checkVisit(v);
        check(v.patientId==r.patientId() && "IN_VISIT".equals(v.visitState),"请核对当前就诊人与就诊状态");
        var item = found(care.lock(line));
        check(item.registerId==visit && "CHECK".equals(item.kind),"检查项目与就诊不匹配");
        check(r.deviceRevision()!=null && r.deviceRevision()>0,"请刷新设备时段");
        Result result = apply(a, item, new Step("schedule",r.revision(),r.appointmentAt(),null,null,null,null,null,
                required(r.device(),20,"检查设备"),r.deviceRevision()));
        item.updatedAt = v.updatedAt = LocalDateTime.now();
        care.save(item);
        visits.save(v);
        audit.event(visit,a.signature(),result.label()+" · "+item.itemName,v.updatedAt);
    }

    Result advance(Actor actor, Item o, Step step) {
        authorize(actor, o);
        return apply(actor,o,step);
    }

    private Result apply(Actor actor, Item o, Step step) {
        check("PAID".equals(o.orderState), "项目需要先缴费且尚未执行");
        Task t = tasks.lockTask(o.id);
        LocalDateTime now = LocalDateTime.now();
        if (t == null) {
            t = new Task();
            t.orderId = o.id;
            t.stage = "READY";
            t.startedBy = actor.signature();
            t.startedAt = now;
        }
        check(step.revision() != null && step.revision() == t.revision && t.revision < Integer.MAX_VALUE, STALE);
        String action = required(step.action(), 20, "执行步骤");
        check(step.readings() == null || step.readings().isEmpty() || action.equals("labReport"),
                "仅检验结果可以附指标");
        check(step.imageCode() == null || action.equals("submit"), "仅检查报告可以附模拟影像");
        check(step.text() == null || Set.of("submit", "reject", "labReport", "record", "rejectSample").contains(action),
                "请在录入步骤填写内容，审核和确认不能修改记录");
        check(step.appointmentAt() == null || action.equals("schedule"), "仅预约步骤可以设置时间");
        check(step.barcode() == null || Set.of("collect","receive","rejectSample").contains(action), "仅标本交接需要核对条码");
        check((step.device()==null && step.deviceRevision()==null) || Set.of("schedule","scheduleNow").contains(action),
                "仅预约检查可以指定设备");
        check(step.sampleType() == null || action.equals("barcode"), "请在生成条码时选定标本类型");

        String label, stage;
        String report = null, reviewer = null, author = null;
        switch (action) {
            case "schedule", "scheduleNow" -> {
                expect(o, t, "CHECK", "READY", "SCHEDULED");
                LocalDateTime minute = now.truncatedTo(ChronoUnit.MINUTES);
                LocalDateTime at = action.equals("scheduleNow") ? minute : step.appointmentAt();
                check(at != null && !at.isBefore(minute) && !at.isAfter(minute.plusDays(30))
                                && at.getSecond() == 0 && at.getNano() == 0,
                        "请选择当前至 30 天内的检查时间，精确到分钟");
                resources.book(o,step.device(),step.deviceRevision(),at);
                t.appointmentAt = at;
                label = t.revision == 0 ? "已预约检查" : "已改约检查";
                stage = "SCHEDULED";
            }
            case "examArrival" -> {
                expect(o,t,"CHECK","SCHEDULED");
                check(!t.appointmentAt.minusMinutes(30).isAfter(now),"请在检查前 30 分钟内办理签到");
                resources.arrive(o.id,now);
                stage = "CHECKED_IN";
                label = "检查已签到";
            }
            case "examCall" -> {
                expect(o,t,"CHECK","CHECKED_IN","EXAM_CALLED");
                resources.call(o.id,now);
                stage = "EXAM_CALLED";
                label = "检查叫号，请前往检查室";
            }
            case "submit" -> {
                expect(o, t, "CHECK", "SCHEDULED", "CHECKED_IN", "EXAM_CALLED", "REWORK");
                check(!t.appointmentAt.isAfter(now), "尚未到检查时间，请先核对预约");
                // Immediate bedside entry can combine signed arrival and submission in one transaction.
                if ("SCHEDULED".equals(t.stage)) resources.arrive(o.id,now);
                resources.release(o.id);
                t.draftText = required(step.text(), 1000, "模拟检查结果");
                check(step.imageCode() == null || IMAGES.contains(step.imageCode()), "请选择内置的模拟影像");
                t.imageCode = step.imageCode();
                t.reviewer = null;
                t.returnReason = null;
                record(t, actor, now);
                stage = "REVIEW";
                label = "检查报告待审核";
            }
            case "approve", "reject" -> {
                expect(o, t, "CHECK", "REVIEW");
                check(!actor.account().equals(t.authorAccount), "请由另一检查工号独立审核");
                t.reviewer = actor.signature();
                if (action.equals("reject")) {
                    t.returnReason = required(step.text(), 160, "退回原因");
                    stage = "REWORK";
                    label = "检查报告退回修改";
                } else {
                    report = t.draftText;
                    author = t.recordedBy;
                    reviewer = t.reviewer;
                    stage = "COMPLETED";
                    label = "检查报告审核通过";
                }
            }
            case "barcode" -> {
                expect(o, t, "LAB", "READY");
                t.sampleType = required(step.sampleType(), 24, "标本类型");
                check(SAMPLES.contains(t.sampleType), "请选择模拟标本类型");
                // Interleaved 2 of 5 encodes pairs of digits, including leading zeroes.
                t.barcode = String.format(Locale.ROOT, "%012d", o.id);
                if (t.barcode.length() % 2 != 0) t.barcode = "0" + t.barcode;
                resources.specimen(actor,o.id,t.barcode,"制码","",now);
                stage = "BARCODED";
                label = "已生成标本条码";
            }
            case "collect" -> {
                expect(o, t, "LAB", "BARCODED", "RECOLLECT");
                check(t.barcode.equals(required(step.barcode(), 20, "标本条码")), "条码与当前项目不符，请重新核对");
                record(t, actor, now);
                resources.specimen(actor,o.id,t.barcode,"采样","",now);
                stage = "COLLECTED";
                label = "已登记采样";
            }
            case "receive", "rejectSample" -> {
                expect(o,t,"LAB","COLLECTED");
                check(t.barcode.equals(required(step.barcode(),20,"标本条码")),"条码不一致，请核对标本");
                if ("receive".equals(action)) {
                    resources.specimen(actor,o.id,t.barcode,"签收","",now);
                    stage = "RECEIVED";
                    label = "检验标本已接收";
                } else {
                    String reason = required(step.text(),200,"拒收原因");
                    resources.specimen(actor,o.id,t.barcode,"拒收",reason,now);
                    check(o.id<1000000000000L && t.revision<10000,"无法生成新条码，请联系检验科");
                    // The new 18-digit I2of5 code can never be mistaken for the first 12-digit specimen.
                    t.barcode = String.format(Locale.ROOT,"91%012d%04d",o.id,t.revision);
                    resources.specimen(actor,o.id,t.barcode,"重采制码","",now);
                    t.returnReason = reason;
                    t.recordedAt = null;
                    t.recordedBy = t.authorAccount = null;
                    stage = "RECOLLECT";
                    label = "标本需重新采集，请前往检验区";
                }
            }
            case "labReport" -> {
                expect(o, t, "LAB", "COLLECTED", "RECEIVED");
                if ("COLLECTED".equals(t.stage)) resources.specimen(actor,o.id,t.barcode,"签收","",now);
                resources.specimen(actor,o.id,t.barcode,"发布","",now);
                check(step.readings() != null && !step.readings().isEmpty(), "分步检验请至少填写一项模拟指标");
                report = required(step.text(), 1000, "检验结果");
                author = actor.signature();
                stage = "COMPLETED";
                label = "已提交检验报告";
            }
            case "signIn" -> {
                expect(o, t, "TREAT", "READY");
                stage = "SIGNED_IN";
                label = "处置执行已签到";
            }
            case "record" -> {
                expect(o, t, "TREAT", "SIGNED_IN", "RECORDED");
                t.draftText = required(step.text(), 1000, "处置记录");
                record(t, actor, now);
                stage = "RECORDED";
                label = "已记录处置过程";
            }
            case "complete" -> {
                expect(o, t, "TREAT", "RECORDED");
                report = t.draftText;
                author = t.recordedBy;
                t.reviewer = reviewer = actor.signature();
                stage = "COMPLETED";
                label = "处置完成确认";
            }
            default -> throw new Fault(400, "未知执行步骤");
        }
        if (report != null) t.draftText = null;
        persist(t, stage, now);
        return new Result(label, report, step.readings(), author, reviewer);
    }
}

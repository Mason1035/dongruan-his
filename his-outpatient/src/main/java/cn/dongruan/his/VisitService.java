package cn.dongruan.his;

import cn.dongruan.his.common.*;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.drugstore.Pharmacy;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VisitService {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired NursingService nursing;
    private final AppointmentService appointments;
    private final RegisterMapper visits;
    private final CareMapper care;
    private final MedicalRecordMapper charts;
    private final ServiceMapper catalog;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;
    private final PaymentMapper payments;
    private final Pharmacy pharmacy;
    private final RefundService refunds;
    private final ClinicalWorkflow workflow;
    private final VisitDrafts drafts;
    private final PrescriptionGroups groups;
    @org.springframework.beans.factory.annotation.Autowired RxWorkflow rxFlow;

    public VisitService(RegisterMapper visits, CareMapper care, MedicalRecordMapper charts, ServiceMapper catalog,
            SubmissionMapper submissions, AuditMapper audit, PaymentMapper payments, Pharmacy pharmacy,
            RefundService refunds, AppointmentService appointments, ClinicalWorkflow workflow,
            VisitDrafts drafts, PrescriptionGroups groups) {
        this.workflow = workflow;
        this.drafts = drafts;
        this.groups = groups;
        this.appointments = appointments;
        this.visits = visits;
        this.care = care;
        this.charts = charts;
        this.catalog = catalog;
        this.submissions = submissions;
        this.audit = audit;
        this.payments = payments;
        this.pharmacy = pharmacy;
        this.refunds = refunds;
    }

    private void active(Visit v) {
        check("IN_VISIT".equals(v.visitState), "请先接诊，再操作病历和医嘱");
    }

    private void event(Actor a, Visit v, String action) {
        v.updatedAt = LocalDateTime.now();
        visits.save(v);
        audit.event(v.id, a.signature(), action, v.updatedAt);
    }

    @Transactional
    public void transition(Actor a, long id, Change change) {
        String action = required(change.action(), 20, "操作");
        if ("cancel".equals(action))
            a.require(REG, PATIENT);
        else
            a.require(DOCTOR);
        submissions.gate();
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        boolean waiting = "WAITING".equals(v.visitState), called = "CALLED".equals(v.visitState);
        LocalDateTime now = LocalDateTime.now();
        if (action.equals("cancel")) {
            boolean expired = "NO_SHOW".equals(v.visitState) || v.visitDay.isBefore(now.toLocalDate());
            check(!expired || a.may(REG), "已过就诊日期，请到挂号窗口核对退费");
            check(waiting || called || "BOOKED".equals(v.visitState) || "NO_SHOW".equals(v.visitState)
                            || "EXPIRED".equals(v.visitState),
                    "就诊已开始或已退号，不能再次退号");
            if ("BOOKED".equals(v.visitState) && change.revision() != null)
                check(change.revision() == v.bookingRevision, "预约已变更，请核对后重新退号");
            v.visitState = "CANCELLED";
            v.endedAt = now;
            refunds.reverse(a, id, 0, "退号退款");
            event(a, v, "已退号并退回挂号费");
            appointments.promote(v.doctorId,v.visitDay,now);
            if (waiting || called)
                appointments.queueChanged();
            return;
        }
        check(!v.visitDay.isAfter(LocalDate.now()), "就诊日未到");
        switch (action) {
            case "call" -> {
                check(waiting || called, "当前不能叫号");
                check(v.visitDay.equals(LocalDate.now()), "只能呼叫今天的候诊号");
                check(visits.calling(v.doctorId, v.visitDay, id) == 0, "此诊室正在叫号，请先接诊或过号");
                nursing.ensureRoomFree(v.doctorId, id);
                v.visitState = "CALLED";
                v.calledAt = now;
                event(a, v, called ? "再次叫号" : "诊室叫号");
            }
            case "skip" -> {
                check(called && v.visitDay.equals(now.toLocalDate()), "只有当日已叫号患者可重新候诊");
                v.visitState = "WAITING";
                v.calledAt = null;
                appointments.requeue(v);
                event(a, v, "过号 · 已排至本诊室队尾");
            }
            case "start" -> {
                check(v.visitDay.equals(now.toLocalDate()), "只能接诊当日已报到的患者");
                check(waiting || called, "请核对患者是否已报到、已接诊或已退号");
                v.visitState = "IN_VISIT";
                v.startedAt = now;
                event(a, v, "开始接诊");
            }
            case "finish" -> {
                active(v);
                Note n = charts.note(id);
                check(n != null && n.confirmedAt() != null, "请先核对报告并确认诊断");
                check(care.items(id).stream().noneMatch(o -> Set.of("UNPAID", "PAID").contains(o.orderState)),
                        "尚有待支付、待执行或待取药项目，请处理完成后再结诊");
                nursing.beforeFinish(v);
                check(care.items(id).stream().noneMatch(RxWorkflow::outstanding),
                        "请先处理驳回处方，关联重开或说明不再开立的原因");
                workflow.requireAcknowledged(id);
                drafts.finish(a, id);
                v.visitState = "FINISHED";
                v.endedAt = now;
                event(a, v, "就诊完成");
            }
            default -> throw new Fault(400, "未知操作");
        }
        if (waiting || called)
            appointments.queueChanged();
    }

    @Transactional
    public void saveNote(Actor a, long id, Note req, Integer draftRevision) {
        a.require(DOCTOR);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        active(v);
        drafts.commit(a, v, req.revision(), draftRevision);
        Note prior = charts.note(id);
        ChartFields details = req.details() == null ? (prior == null ? null : prior.details())
                : req.details().normalized(true);
        if (prior != null) charts.snapshot(id, "升级前存档", prior.details());
        Note note = new Note(id, required(req.complaint(), 500, "主诉"), clean(req.history(), 1000, "现病史"),
                clean(req.allergy(), 250, "过敏史"), clean(req.diagnosis(), 500, "诊断"),
                clean(req.advice(), 1000, "处理意见"), req.revision() + 1, LocalDateTime.now(), null, details);
        check(req.revision() >= 0 && req.revision() < Integer.MAX_VALUE, "请重新载入病历");
        if (req.revision() == 0)
            charts.addNote(note);
        else
            check(charts.updateNote(note) == 1, "病历已有新版本，请重新打开");
        charts.snapshot(id, a.signature(), details);
        event(a, v, "保存病历 · 第 " + note.revision() + " 版");
    }

    private boolean readyForDiagnosis(long id) {
        return care.items(id).stream().noneMatch(
                i -> !"RX".equals(i.kind) && Set.of("UNPAID", "PAID").contains(i.orderState));
    }

    @Transactional
    public void confirmDiagnosis(Actor a, long id, Integer revision) {
        a.require(DOCTOR);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        active(v);
        drafts.requireSaved(a, id);
        Note n = charts.note(id);
        check(n != null && !n.diagnosis().isBlank(), "请填写诊断并保存病历");
        workflow.requireAcknowledged(id);
        check(readyForDiagnosis(id), "仍有医技申请待缴费或待执行，请先核对结果");
        charts.snapshot(id, "升级前存档", n.details());
        check(revision != null && revision == n.revision()
                        && charts.confirm(id, revision, LocalDateTime.now()) == 1,
                "病历已更新或已确诊，请重新打开");
        nursing.closeReturn(v, a);
        charts.snapshot(id, a.signature(), n.details());
        event(a, v, "医生确认诊断");
    }

    record Charge(Visit visit, Item order) {}

    List<Charge> quoteItems(Actor a, long id, List<Long> ids) {
        a.require(REG, PATIENT);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        active(v);
        List<Charge> result = new ArrayList<>();
        Map<Integer, Item> requiredStock = new TreeMap<>();
        // Lock one visit, then its orders by id, then the drug rows by product.
        for (long orderId : ids.stream().sorted().toList()) {
            Item item = found(care.lock(orderId));
            check(item.registerId == id, "项目与就诊记录不匹配");
            check("UNPAID".equals(item.orderState), "此项目已缴费或已作废，无需再次支付");
            if ("RX".equals(item.kind)) {
                Item total = requiredStock.computeIfAbsent(item.itemId, key -> new Item());
                total.itemId = item.itemId;
                total.quantity += item.quantity;
            }
            result.add(new Charge(v, item));
        }
        if (!requiredStock.isEmpty()) {
            Note n = charts.note(id);
            check(n != null && n.confirmedAt() != null && readyForDiagnosis(id), "请先确认诊断");
            requiredStock.values().forEach(pharmacy::checkStock);
        }
        return result;
    }

    void collect(Actor a, Charge charge, String method) {
        Item item = charge.order();
        if ("RX".equals(item.kind)) rxFlow.step(a, item, "REVIEW");
        item.orderState = "PAID";
        item.updatedAt = LocalDateTime.now();
        care.save(item);
        event(a, charge.visit(), method + " · " + item.itemName);
    }

    static Usage validateUsage(Usage u) {
        check(u.days() > 0 && u.days() <= 365, "请核对用药天数（1–365）");
        return new Usage(required(u.route(), 30, "用法"), required(u.dose(), 40, "单次用量"),
                required(u.frequency(), 40, "频次"), u.days());
    }
    private BigDecimal number(String text) {
        String value = required(text, 20, "检验值及参考范围");
        if (!value.matches("-?[0-9]{1,10}([.][0-9]{1,6})?"))
            throw new Fault(400, "请填写有效数字，最多保留 6 位小数");
        return new BigDecimal(value);
    }
    // Staff supply the simulated reference interval. No clinical defaults or diagnoses.
    private List<Reading> results(List<Reading> input) {
        if (input == null || input.isEmpty())
            return List.of();
        check(input.size() <= 20, "每张检验单最多 20 项指标");
        List<Reading> output = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Reading row : input) {
            check(row != null, "请核对检验指标");
            String name = required(row.name(), 40, "指标名");
            check(names.add(name), "同一检验报告的指标名不能重复");
            BigDecimal low = number(row.low()), high = number(row.high()), value = number(row.value());
            check(low.compareTo(high) <= 0, "参考下限不能高于上限");
            String flag = value.compareTo(low) < 0 ? "LOW" : value.compareTo(high) > 0 ? "HIGH" : "NORMAL";
            output.add(new Reading(name, value.toPlainString(), required(row.unit(), 20, "单位"),
                    low.toPlainString(), high.toPlainString(), flag));
        }
        return output;
    }

    @Transactional
    public void order(Actor a, long id, NewOrder req) {
        a.require(DOCTOR);
        // Catalog changes and new orders must serialize before the visit lock.
        if (!"RX".equals(req.kind()))
            submissions.gate();
        Visit v = beginOrder(a, id, req.requestKey());
        createOrder(a, v, charts.note(id), req);
    }

    @Transactional
    public void orderGroup(Actor a, long id, PrescriptionGroups.Selection selection) {
        policy.guard(a,"RX_GROUP");
        a.require(DOCTOR);
        Visit v = beginOrder(a, id, selection.requestKey());
        Note note = charts.note(id);
        check(note != null && note.revision() == selection.noteRevision(), "病历已更新，请重新核对");
        for (var line : groups.selected(a, selection)) {
            createOrder(a, v, note, new NewOrder("RX", line.itemId(), line.quantity(),
                    line.instruction(), selection.requestKey(), line.usage(), null, selection.noteRevision(),
                    selection.reviewed(), selection.duplicateReviewed(), selection.expectedPrices()==null ? null :
                    selection.expectedPrices().getOrDefault(line.itemId(),-1)));
        }
    }

    private Visit beginOrder(Actor a, long id, String key) {
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        active(v);
        drafts.requireSaved(a, id);
        submissions.claim(required(key, 80, "医嘱请求编号"));
        return v;
    }

    private void createOrder(Actor a, Visit v, Note note, NewOrder req) {
        long id = v.id;
        check(note != null, "开单前请先保存病历");
        Item o = new Item();
        o.registerId = id;
        o.kind = required(req.kind(), 10, "项目类型");
        o.itemId = req.itemId();
        o.quantity = req.quantity();
        o.instruction = clean(req.instruction(), 160, "备注");
        if (o.kind.equals("RX")) {
            check(note.confirmedAt() != null, "医技完成并确认诊断后才能开处方");
            check(readyForDiagnosis(id), "仍有待处理的医技申请");
            check(o.quantity >= 1 && o.quantity <= 20, "处方数量应为 1 至 20");
            rxFlow.validate(id,note,req);
            pharmacy.price(o);
            check(req.expectedPriceFen()==null || req.expectedPriceFen()==o.unitPrice,
                    "药品单价已更新，请刷新后重新核对处方");
        } else {
            check(req.replacesId() == null, "只有处方可以关联重开");
            check(note.confirmedAt() == null, "已确诊。如需补开医技项目，请先修改并保存病历");
            nursing.closeReturn(v, a);
            ServiceItem t = catalog.service(o.itemId, o.kind);
            if (t == null)
                throw new Fault(400, "项目已停用或类别不匹配，请刷新后重新选择");
            o.quantity = 1;
            o.unitPrice = t.price();
            o.itemName = t.name();
        }
        o.orderState = "UNPAID";
        o.createdAt = o.updatedAt = LocalDateTime.now();
        care.add(o);
        if (req.usage() != null) {
            check("RX".equals(o.kind), "只有处方可填写用法用量");
            rxFlow.issue(a,o,req);
            care.storeDocument(o.id,
                    new ClinicalDocument(validateUsage(req.usage()), List.of(), a.signature(), null, null, null));
        }
        event(a, v, (req.replacesId() == null ? "开立" : "关联驳回单 #" + req.replacesId() + " 重开") + " · " + o.itemName);
    }

    private void publish(Item o, String report, List<Reading> readings, String author, String reviewer) {
        o.report = required(report, 1000, "结果或处置记录");
        care.storeDocument(o.id, new ClinicalDocument(null, results(readings), author, null, null, reviewer));
        o.orderState = "DONE";
    }

    @Transactional
    public void advance(Actor a, long id, long lineId, ClinicalWorkflow.Step step) {
        a.require(CHECK, LAB, TREAT);
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        active(v);
        Item o = found(care.lock(lineId));
        check(o.registerId == id, "项目与就诊记录不匹配");
        var result = workflow.advance(a, o, step);
        if (result.report() != null)
            publish(o, result.report(), result.readings(), result.author(), result.reviewer());
        o.updatedAt = LocalDateTime.now();
        care.save(o);
        event(a, v, result.label() + " · " + o.itemName);
    }

    @Transactional
    public void process(Actor a, long id, long lineId, Change change) {
        String action = required(change.action(), 20, "操作");
        switch (action) {
            case "pay" -> throw new Fault(409, "请使用模拟收银台完成缴费");
            case "refund" -> a.require(REG);
            case "void", "closeRx" -> a.require(DOCTOR);
            case "report" -> a.require(CHECK, LAB, TREAT);
            case "reviewRx", "prepareRx", "checkRx", "dispense", "return", "reject" -> a.require(PHARMACY);
            default -> throw new Fault(400, "不支持此操作");
        }
        if("refund".equals(action))policy.guard(a,"REFUND");
        if("return".equals(action))policy.guard(a,"RETURN_DRUG");
        if("report".equals(action) && a.role()!=ADMIN)policy.guard(a,a.role().name()+"_QUICK");
        // A void also closes the active payment. Take the same gate as the notifier.
        if ("void".equals(action))
            submissions.gate();
        // All commands acquire locks in the same order: visit -> order -> inventory.
        Visit v = found(visits.lock(id));
        a.checkVisit(v);
        Item o = found(care.lock(lineId));
        check(o.registerId == id, "项目与就诊记录不匹配");
        boolean rx = "RX".equals(o.kind), paid = "PAID".equals(o.orderState),
                unpaid = "UNPAID".equals(o.orderState);
        String label;
        boolean reverse = false;
        check(change.readings() == null || change.readings().isEmpty()
                        || ("report".equals(action) && "LAB".equals(o.kind)),
                "仅检验结果可以附指标");
        if (!"return".equals(action))
            active(v);
        switch (action) {
            case "refund" -> {
                check(paid, "仅已支付且未执行的项目可退费");
                if (rx) {
                    check(RxWorkflow.refundable(o), "药房已开始处理，请联系药师先核对并驳回退款");
                    rxFlow.step(a,o,"REFUNDED");
                } else workflow.cancelForRefund(o.id);
                label = "窗口退费";
                reverse = true;
                o.orderState = "REFUNDED";
            }
            case "void" -> {
                check(unpaid, "只能作废未缴费项目");
                if (rx) rxFlow.step(a,o,"VOID");
                label = "医嘱作废";
                payments.voidPayment(lineId, LocalDateTime.now());
                o.orderState = "VOID";
            }
            case "report" -> {
                ClinicalWorkflow.authorize(a, o);
                check(paid, "项目需要先缴费且尚未执行");
                workflow.requireQuick(o.id);
                publish(o, change.text(), change.readings(), a.signature(), null);
                label = "提交结果";
            }
            case "closeRx" -> {
                rxFlow.close(a, o, change.text());
                label = "医生已核对驳回，不再开立";
            }
            case "reviewRx", "prepareRx", "checkRx", "dispense" -> {
                check(readyForDiagnosis(id), "请先完成医技并由门诊医生确认诊断");
                label = rxFlow.advance(a, o, charts.note(id), action);
                if ("dispense".equals(action)) {
                    pharmacy.dispense(a, o, false);
                    o.orderState = "DONE";
                }
            }
            case "reject", "return" -> {
                boolean rejected = "reject".equals(action);
                check(rx && (rejected ? paid : "DONE".equals(o.orderState)),
                        rejected ? "只能驳回已付且未发药的处方" : "只能退回已发放的处方");
                String reason = required(change.text(), 120, rejected ? "驳回原因" : "退药原因");
                rxFlow.step(a,o,rejected ? "REJECTED" : "RETURNED");
                ClinicalDocument prev = o.document;
                care.storeDocument(lineId,
                        new ClinicalDocument(prev == null ? null : prev.usage(), List.of(),
                                prev == null ? null : prev.author(), rejected ? "REJECTED" : "RETURNED", reason,
                                a.signature()));
                // PAID only reserves inventory. Only actually dispensed packs can be put back.
                if (!rejected)
                    pharmacy.dispense(a, o, true);
                o.orderState = rejected ? "REFUNDED" : "RETURNED";
                label = rejected ? "审方驳回退款" : "退药退款";
                reverse = true;
            }
            default -> throw new Fault(400, "不支持此操作");
        }
        o.updatedAt = LocalDateTime.now();
        if (reverse)
            refunds.reverse(a, id, lineId, label);
        care.save(o);
        event(a, v, label + " · " + o.itemName);
    }
}

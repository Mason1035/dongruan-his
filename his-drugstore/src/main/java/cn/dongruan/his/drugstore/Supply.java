package cn.dongruan.his.drugstore;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.PHARMACY;
import static cn.dongruan.his.drugstore.Pharmacy.bounded;
import static cn.dongruan.his.drugstore.SupplyMapper.*;

import cn.dongruan.his.common.AuditMapper;
import cn.dongruan.his.common.SubmissionMapper;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Supply {
    private final SupplyMapper supply;
    private final DrugMapper inventory;
    private final StockMapper stock;
    private final Pharmacy pharmacy;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;

    public Supply(SupplyMapper supply, DrugMapper inventory, StockMapper stock, Pharmacy pharmacy,
            SubmissionMapper submissions, AuditMapper audit) {
        this.supply = supply;
        this.inventory = inventory;
        this.stock = stock;
        this.pharmacy = pharmacy;
        this.submissions = submissions;
        this.audit = audit;
    }

    public record SupplierForm(String code, String name, String contact, String phone, Boolean enabled,
            Integer revision, String requestKey) {}
    public record PurchaseLine(int drugId, String batchCode, LocalDate expiresOn, Integer quantity,
            Integer unitCostFen) {}
    public record PurchaseForm(long supplierId, String deliveryNo, String remark, List<PurchaseLine> lines,
            String requestKey) {}
    public record Decision(String requestKey, String reason) {}
    public record Review(String requestKey, String decision, String reason) {}
    public record CountForm(long batchId, Integer bookQty, Long lastMovementId, Integer countedQty,
            String reason, String requestKey) {}
    public record Order(@JsonUnwrapped Purchase purchase, List<Line> lines, long totalFen) {}
    public record Page<T>(List<T> rows, long total) {}

    private void claim(String key) {
        submissions.gate();
        submissions.claim(required(key, 80, "请求编号"));
    }

    private static String identifier(String value, int length, String field) {
        String code = required(value, length, field).toUpperCase(Locale.ROOT);
        if (code.length() > length || !code.matches("[A-Z0-9][A-Z0-9._-]*"))
            throw new Fault(400, field + "请使用英文、数字、点、下划线或短横线，以字母或数字开头");
        return code;
    }

    public List<Supplier> suppliers(Actor actor) {
        actor.require(PHARMACY);
        return supply.suppliers();
    }

    @Transactional
    public long saveSupplier(Actor actor, Long id, SupplierForm form) {
        actor.require(PHARMACY);
        String code = identifier(form.code(), 24, "供应商编码");
        String name = required(form.name(), 64, "供应商名称");
        String contact = clean(form.contact(), 24, "联系人");
        String phone = clean(form.phone(), 30, "联系电话");
        if (!phone.isEmpty() && (!phone.matches("[+0-9() -]{5,30}") || phone.replaceAll("[^0-9]", "").length() < 5))
            throw new Fault(400, "请核对联系电话");
        if (form.enabled() == null || id != null && form.revision() == null)
            throw new Fault(400, "请核对供应商状态和版本");
        claim(form.requestKey());
        var now = LocalDateTime.now();
        var supplier = new Supplier(id == null ? 0 : id, code, name, contact, phone, form.enabled(),
                id == null ? 1 : form.revision(), actor.signature(), now);
        String action;
        if (id == null) {
            supply.insertSupplier(supplier);
            id = found(supply.supplierId(code));
            action = "新增";
        } else {
            var previous = found(supply.lockSupplier(id));
            check(previous.code().equals(code), "供应商编码不可更改");
            check(supply.editSupplier(supplier) == 1, "供应商档案已变动，请刷新后核对");
            action = previous.enabled() == supplier.enabled() ? "编辑" : supplier.enabled() ? "启用" : "停用";
        }
        audit.event(null, actor.signature(), action + "供应商 · " + code + " " + name, now);
        return id;
    }

    private Supplier enabled(long id) {
        var supplier = found(supply.lockSupplier(id));
        check(supplier.enabled(), "供应商已停用，请核对档案后再操作");
        return supplier;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long purchase(Actor actor, PurchaseForm form) {
        actor.require(PHARMACY);
        if (form.lines() == null || form.lines().isEmpty() || form.lines().size() > 30)
            throw new Fault(400, "每张采购单需填写 1 至 30 条明细");
        String delivery = identifier(form.deliveryNo(), 32, "送货单号");
        String remark = clean(form.remark(), 96, "采购备注");
        claim(form.requestKey());
        var supplier = enabled(form.supplierId());
        check(supply.purchaseId(supplier.id(), delivery) == null, "该供应商的送货单号已登记，请勿重复录入");
        var now = LocalDateTime.now();
        supply.insertPurchase(supplier, delivery, remark, actor.signature(), now);
        long id = found(supply.purchaseId(supplier.id(), delivery));
        var distinct = new HashSet<String>();
        int lineNo = 0;
        for (var line : form.lines()) {
            if (line == null || line.drugId() < 1)
                throw new Fault(400, "请选择采购药品");
            int quantity = bounded(line.quantity(), 1, 1000000, "采购数量");
            int cost = bounded(line.unitCostFen(), 1, 999999, "采购单价（分）");
            String code = Pharmacy.code(required(line.batchCode(), 32, "采购批号"));
            if (line.expiresOn() == null || line.expiresOn().isBefore(now.toLocalDate())
                    || line.expiresOn().getYear() > 9999)
                throw new Fault(400, "请填写未过期的有效日期");
            check(distinct.add(line.drugId() + "/" + code), "同一药品的相同批号请合并为一条明细");
            var product = inventory.lockActive(line.drugId());
            var lots = stock.lockBatches(line.drugId());
            check(lots.stream().mapToLong(StockMapper.Batch::quantity).sum() == product.quantity(),
                    "批次与总库存不一致，请先核查");
            for (var lot : lots)
                if (lot.code().equals(code))
                    check(lot.expiresOn().equals(line.expiresOn()), "同批号的有效期须一致，请核对采购批次");
            supply.insertLine(id, ++lineNo, line.drugId(), code, line.expiresOn(), quantity, cost);
        }
        audit.event(null, actor.signature(), "创建采购单 #" + id + " · " + delivery + " · " + lineNo + " 条", now);
        return id;
    }

    private Purchase pending(long id, String key) {
        claim(key);
        var order = found(supply.lockPurchase(id));
        check(order.state().equals("PENDING"), "采购单已入库或作废，请勿重复操作");
        return order;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void receive(Actor actor, long id, Decision command) {
        actor.require(PHARMACY);
        var order = pending(id, command.requestKey());
        check("APPROVED".equals(order.approvalDecision()), "请先由运营管理员批准采购单");
        enabled(order.supplierId());
        var lines = supply.lines(List.of(id));
        check(!lines.isEmpty(), "采购单无有效明细，无法入库");
        var now = LocalDateTime.now();
        // A single transaction owns the order, every product and all matching movements.
        for (var line : lines) {
            var drug = inventory.lockActive(line.drugId());
            var lots = stock.lockBatches(drug.id());
            check(lots.stream().mapToLong(StockMapper.Batch::quantity).sum() == drug.quantity(),
                    "批次与总库存不一致，请先核查");
            var portion = pharmacy.inbound(drug.id(), lots, line.batchCode(), line.expiresOn(), line.quantity());
            long movement = pharmacy.move(new StockMapper.Movement(0, drug.id(), null, line.quantity(),
                    "采购入库 · #" + id, actor.signature(), now), List.of(portion));
            check(supply.linkMovement(id, line.lineNo(), movement) == 1, "采购明细已入库，请刷新后核对");
        }
        check(supply.finish(id, "RECEIVED", actor.signature(), now, null) == 1, "采购单状态已变化");
        audit.event(null, actor.signature(), "验收入库 #" + id + " · " + order.deliveryNo(), now);
    }

    @Transactional
    public void cancel(Actor actor, long id, Decision command) {
        actor.require(PHARMACY);
        String reason = required(command.reason(), 80, "作废原因");
        pending(id, command.requestKey());
        var now = LocalDateTime.now();
        check(supply.finish(id, "CANCELLED", actor.signature(), now, reason) == 1, "采购单状态已变化");
        audit.event(null, actor.signature(), "作废采购单 #" + id + " · " + reason, now);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int count(Actor actor, int id, CountForm form) {
        actor.require(PHARMACY);
        int actual = bounded(form.countedQty(), 0, 1000000, "实盘数量");
        int expected = bounded(form.bookQty(), 0, 1000000, "账面数量");
        String reason = required(form.reason(), 64, "盘点说明");
        claim(form.requestKey());
        var drug = inventory.lockActive(id);
        var lots = stock.lockBatches(id);
        var lot = lots.stream().filter(b -> b.id() == form.batchId()).findFirst()
                .orElseThrow(() -> new Fault(409, "所选批次与药品不匹配"));
        check(lots.stream().mapToLong(StockMapper.Batch::quantity).sum() == drug.quantity(),
                "批次与总库存不一致，请先核查");
        // Comparing the last movement also catches a concurrent issue and return with no net change.
        check(expected == lot.quantity() && form.lastMovementId() != null
                        && form.lastMovementId() == lot.lastMovementId(),
                "盘点期间该批次已变动，请重新加载并清点");
        int delta = actual - lot.quantity();
        var now = LocalDateTime.now();
        if (lot.expiresOn().isBefore(now.toLocalDate()))
            check(delta <= 0, "已过期批次只可盘亏或登记账实相符");
        else if (delta < 0)
            check(drug.available() >= -delta, "盘亏后有效库存不足，不能动用已缴费处方预留量");
        Long movement = null;
        if (delta != 0) {
            var transaction = new StockMapper.Movement(0, id, null, delta,
                    (delta > 0 ? "盘盈" : "盘亏") + " · " + reason, actor.signature(), now);
            movement = pharmacy.move(transaction, List.of(new StockMapper.Portion(lot.id(), Math.abs(delta))));
        }
        supply.insertCount(lot, actual, reason, actor.signature(), now, movement);
        audit.event(null, actor.signature(), "批次盘点 · " + drug.code() + " " + lot.code()
                + " · " + expected + " → " + actual, now);
        return delta;
    }

    private static long offset(int page, int size) {
        bounded(size, 1, 50, "每页条数");
        if (page < 1)
            throw new Fault(400, "页码须大于 0");
        return (page - 1L) * size;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Order> purchases(Actor actor, String state, String q, int page, int size) {
        actor.require(PHARMACY);
        if (!Set.of("", "PENDING", "RECEIVED", "CANCELLED").contains(state))
            throw new Fault(400, "请选择有效的采购状态");
        return list(state, q, page, size, false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Order> approvals(Actor actor, String state, String q, int page, int size) {
        actor.require(Role.MANAGER);
        if (!Set.of("AWAITING", "APPROVED", "DECLINED").contains(state))
            throw new Fault(400, "请核对审批状态");
        return list(state, q, page, size, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void decide(Actor actor, long id, Review review) {
        actor.require(Role.MANAGER);
        String reason = required(review.reason(), 80, "审批意见");
        String decision = required(review.decision(), 10, "审批决定");
        check("APPROVED".equals(decision) || "DECLINED".equals(decision), "请选择批准或驳回");
        Purchase order = pending(id, review.requestKey());
        check(order.approvalDecision() == null, "此单已经审批，请刷新后核对");
        check(!order.createdBy().endsWith(" · " + actor.account()), "制单人与审批人不能使用同一工号");
        var now = LocalDateTime.now();
        boolean approve = "APPROVED".equals(decision);
        if (approve) {
            enabled(order.supplierId());
            var lines = supply.lines(List.of(id));
            check(!lines.isEmpty() && lines.stream().noneMatch(l -> l.expiresOn().isBefore(now.toLocalDate())),
                    "明细为空或已有过期批次，请退回药库");
        } else {
            check(supply.finish(id, "CANCELLED", actor.signature(), now, reason) == 1, "采购单状态已变化");
        }
        supply.decide(id, decision, reason, actor.signature(), now);
        audit.event(null, actor.signature(), (approve ? "批准" : "驳回") + "采购单 #" + id + " · " + order.deliveryNo(), now);
    }

    private Page<Order> list(String state, String q, int page, int size, boolean review) {
        String term = clean(q, 64, "检索词").toUpperCase(Locale.ROOT);
        var orders = supply.purchases(state, term, size, offset(page, size));
        long total = supply.purchaseTotal(state, term);
        if (orders.isEmpty())
            return new Page<>(List.of(), total);
        var lines = supply.lines(orders.stream().map(Purchase::id).toList()).stream()
                .map(l -> review ? new Line(l.purchaseId(),l.lineNo(),l.drugId(),l.code(),l.name(),l.spec(),l.unit(),
                        l.batchCode(),l.expiresOn(),l.quantity(),l.unitCostFen(),null) : l)
                .collect(Collectors.groupingBy(Line::purchaseId));
        return new Page<>(orders.stream().map(p -> {
            var items = lines.getOrDefault(p.id(), List.of());
            return new Order(p, items, items.stream().mapToLong(l -> (long) l.quantity() * l.unitCostFen()).sum());
        }).toList(), total);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Count> counts(Actor actor, boolean changed, String q, int page, int size) {
        actor.require(PHARMACY);
        String term = clean(q, 64, "检索词").toUpperCase(Locale.ROOT);
        int diff = changed ? 1 : 0;
        return new Page<>(supply.counts(diff, term, size, offset(page, size)), supply.countTotal(diff, term));
    }

    public List<Alert> expiry(Actor actor, int days) {
        actor.require(PHARMACY);
        LocalDate today = LocalDate.now();
        return supply.alerts(today, today.plusDays(bounded(days, 0, 365, "预警天数")));
    }
}

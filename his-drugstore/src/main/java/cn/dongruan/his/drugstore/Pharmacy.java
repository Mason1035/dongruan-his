package cn.dongruan.his.drugstore;

import cn.dongruan.his.common.SubmissionMapper;
import cn.dongruan.his.common.AuditMapper;
import cn.dongruan.his.drugstore.StockMapper.Movement;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import static cn.dongruan.his.drugstore.DrugMapper.*;
import java.time.*;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Pharmacy {
    private final DrugMapper inventory;
    private final StockMapper stock;
    private final SubmissionMapper submissions;
    private final AuditMapper audit;

    public Pharmacy(DrugMapper inventory, StockMapper stock, SubmissionMapper submissions, AuditMapper audit) {
        this.inventory = inventory;
        this.stock = stock;
        this.submissions = submissions;
        this.audit = audit;
    }

    static int bounded(Integer amount, int min, int max, String field) {
        if (amount == null || amount < min || amount > max)
            throw new Fault(400, field + "应在 " + min + " 和 " + max + " 之间");
        return amount;
    }

    @Transactional
    public int create(Actor actor, DrugDraft d) {
        actor.require(PHARMACY);
        String code = required(d.code(), 24, "药品编码").toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9][A-Z0-9_-]{1,23}"))
            throw new Fault(400, "请输入 2 至 24 位药品编码，以字母或数字开头");
        String name = required(d.name(), 32, "药品名称");
        String spec = required(d.spec(), 32, "药品规格");
        String unit = required(d.unit(), 8, "包装单位");
        String manufacturer = clean(d.manufacturer(), 96, "生产厂家");
        int price = bounded(d.priceFen(), 1, 999999, "单价（分）");
        int threshold = bounded(d.thresholdQty(), 0, 1000000, "预警值");
        int quantity = bounded(d.quantity(), 0, 1000000, "初始库存");
        LocalDate expiry = d.expirationDate();
        if (expiry == null || expiry.isBefore(LocalDate.now()) || expiry.getYear() > 9999)
            throw new Fault(400, "请填写未过期的有效日期");
        submissions.gate();
        submissions.claim(required(d.requestKey(), 80, "请求编号"));
        check(inventory.byCode(code) == null, "药品编码已存在，请核对后重试");
        inventory.create(code, name, spec, unit, BigDecimal.valueOf(price, 2), manufacturer);
        int id = found(inventory.byCode(code));
        stock.initialize(id, threshold, expiry);
        LocalDateTime time = LocalDateTime.now();
        stock.open(id, code(d.batchCode()), expiry);
        if (quantity > 0)
            move(new Movement(0, id, null, quantity, "建档入库", actor.signature(), time),
                    List.of(new StockMapper.Portion(stock.lockBatches(id).get(0).id(), quantity)));
        audit.event(null, actor.signature(), "药品建档 · " + code + " " + name + " " + quantity + unit, time);
        return id;
    }

    @Transactional
    public void threshold(Actor actor, int id, Threshold setting) {
        actor.require(PHARMACY);
        int value = bounded(setting.thresholdQty(), 0, 1000000, "预警值");
        Drug drug = inventory.lockActive(id);
        check(setting.previousQty() != null && setting.previousQty() == drug.thresholdQty(),
                "预警值已被更新，请刷新后再试");
        if (value == drug.thresholdQty())
            return;
        stock.threshold(id, value);
        audit.event(null, actor.signature(),
                "库存预警 · " + drug.name() + " " + drug.thresholdQty() + " → " + value, LocalDateTime.now());
    }

    // Paid, undispensed items reserve stock. A refund releases it, and dispensing
    // replaces the reservation with a physical movement in the same transaction.
    public Drug checkStock(Item line) {
        Drug drug = inventory.lockActive(line.itemId);
        check(!drug.expirationDate().isBefore(LocalDate.now()), "该批次已到期");
        check(drug.available() >= line.quantity, "可用库存不足，请核对药库或待发药处方");
        return drug;
    }

    public void price(Item line) {
        Drug drug = checkStock(line);
        line.itemName = drug.name() + " · " + drug.spec();
        line.unitPrice = drug.getPriceFen();
    }

    public List<StockMapper.Batch> batches(Actor actor, int id) {
        actor.require(PHARMACY);
        var rows = stock.batches(id);
        // An empty, balanced catalog entry must still allow opening the first batch form.
        if (rows.isEmpty())
            check(Integer.valueOf(0).equals(inventory.quantity(id)), "未找到该药品的批次信息，请核对库存");
        return rows;
    }

    static String code(String text) {
        if (text == null || text.isBlank())
            return "INITIAL";
        String value = required(text, 32, "批号").toUpperCase(Locale.ROOT);
        if (!value.matches("[A-Z0-9][A-Z0-9._-]{0,31}"))
            throw new Fault(400, "批号请使用英文、数字、点、下划线或短横线，以字母或数字开头");
        return value;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adjust(Actor actor, int id, StockChange c) {
        actor.require(PHARMACY);
        check(c.delta() != 0 && c.delta() >= -10000 && c.delta() <= 10000, "单次变动须在 1 到 10000 之间");
        submissions.gate();
        submissions.claim(required(c.requestKey(), 80, "请求编号"));
        Drug drug = inventory.lockActive(id);
        String why = required(c.reason(), 80, "调整原因");
        List<StockMapper.Batch> lots = stock.lockBatches(id);
        // Fresh non-sample catalogs have no artificial lots. A zero balance can receive its first batch.
        check(lots.stream().mapToLong(StockMapper.Batch::quantity).sum() == drug.quantity(),
                "批次与总库存不一致，请先核查");
        check(c.delta() > 0 || !lots.isEmpty(), "还没有库存，无法出库");
        int amount = Math.abs(c.delta());
        List<StockMapper.Portion> parts;
        if (c.delta() > 0) {
            parts = List.of(inbound(id, lots, c.batchCode(), c.expirationDate(), amount));
        } else if (c.batchCode() != null && !c.batchCode().isBlank()) {
            String code = code(c.batchCode());
            var lot = lots.stream()
                              .filter(b -> b.code().equals(code))
                              .findFirst()
                              .orElseThrow(() -> new Fault(409, "批号不存在"));
            check(lot.quantity() >= amount, "该批次实存不足");
            if (!lot.expiresOn().isBefore(LocalDate.now()))
                check(drug.available() >= amount, "不能动用已缴费处方预留量");
            parts = List.of(new StockMapper.Portion(lot.id(), amount));
        } else {
            check(drug.available() >= amount, "可用库存不足，不能动用已缴费处方预留量");
            parts = earliest(lots, amount);
        }
        move(new Movement(0, id, null, c.delta(), why, actor.signature(), LocalDateTime.now()), parts);
        audit.event(null, actor.signature(),
                "盘点 " + drug.name() + " " + (c.delta() > 0 ? "+" : "") + c.delta() + drug.unit(),
                LocalDateTime.now());
    }

    // All receipts use the same immutable batch identity. Callers lock the product and its lots first.
    StockMapper.Portion inbound(int id, List<StockMapper.Batch> lots, String batchCode,
            LocalDate expires, int quantity) {
        boolean automatic = batchCode == null || batchCode.isBlank();
        check(!automatic || lots.size() == 1, lots.isEmpty() ? "首次入库请填写批号和有效期" : "多批次入库需明确批号");
        String lotCode = automatic ? lots.get(0).code() : code(batchCode);
        var current = lots.stream().filter(b -> b.code().equals(lotCode)).findFirst();
        if (current.isPresent()) {
            check(expires == null || expires.equals(current.get().expiresOn()),
                    "同批号的有效期须一致，请核对或换一个新批号");
            expires = current.get().expiresOn();
        }
        check(expires != null && !expires.isBefore(LocalDate.now()) && expires.getYear() <= 9999,
                "入库批次需填写未过期的有效日期");
        if (current.isEmpty()) {
            stock.open(id, lotCode, expires);
            current = stock.lockBatches(id).stream().filter(b -> b.code().equals(lotCode)).findFirst();
        }
        return new StockMapper.Portion(current.orElseThrow().id(), quantity);
    }

    // The product row is locked first. Consume usable lots in (expiry, id) order, never expired lots.
    private List<StockMapper.Portion> earliest(List<StockMapper.Batch> lots, int quantity) {
        var parts = new ArrayList<StockMapper.Portion>();
        LocalDate today = LocalDate.now();
        for (var lot : lots) {
            if (lot.expiresOn().isBefore(today) || lot.quantity() <= 0)
                continue;
            int use = Math.min(quantity, lot.quantity());
            parts.add(new StockMapper.Portion(lot.id(), use));
            quantity -= use;
            if (quantity == 0)
                break;
        }
        check(quantity == 0, "有效期内的库存不足，发药前请核对批次");
        return parts;
    }

    public void dispense(Actor actor, Item item, boolean undo) {
        actor.require(PHARMACY);
        check(item.kind.equals("RX"), "仅可处理药房处方");
        // A historical return must always reference the dispensed product and the original lot.
        if (undo)
            found(inventory.lock(item.itemId));
        else
            inventory.lockActive(item.itemId);
        var lots = stock.lockBatches(item.itemId);
        var parts = undo ? stock.dispensed(item.itemId, item.id) : earliest(lots, item.quantity);
        if (undo && parts.isEmpty()) {
            // Pre-2.1 prescriptions were dispensed before per-batch tracking.
            var legacy = lots.stream()
                                 .filter(b -> b.code().equals("INITIAL"))
                                 .findFirst()
                                 .orElseThrow(() -> new Fault(409, "原发药批次缺失，请核对历史记录"));
            parts = List.of(new StockMapper.Portion(legacy.id(), item.quantity));
        }
        move(new Movement(0, item.itemId, item.id, undo ? item.quantity : -item.quantity,
                     undo ? "退药入库" : "处方发药", actor.signature(), LocalDateTime.now()),
                parts);
    }

    long move(Movement m, List<StockMapper.Portion> parts) {
        check(parts.stream().mapToInt(StockMapper.Portion::quantity).sum() == Math.abs(m.delta()),
                "批次明细与总量不一致");
        check(stock.adjust(m.drugId(), m.delta()) == 1, "库存不足或数量超出上限");
        var row = new StockMapper.MovementKey(m);
        stock.log(row);
        check(row.id > 0, "库存流水创建失败");
        for (var p : parts) {
            int delta = Integer.signum(m.delta()) * p.quantity();
            check(stock.moveBatch(m.drugId(), p.batchId(), delta) == 1, "批次存量已变动，请刷新后重试");
            stock.trace(row.id, p.batchId(), delta);
        }
        return row.id;
    }
}

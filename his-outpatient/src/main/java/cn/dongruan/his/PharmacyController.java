package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import cn.dongruan.his.drugstore.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api")
public class PharmacyController {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    private final Access access;
    private final HttpServletRequest request;
    private final Pharmacy pharmacy;
    private final StockMapper stock;
    private final Supply supply;
    private final RxWorkflow rx;

    public PharmacyController(
            Access access, HttpServletRequest request, Pharmacy pharmacy, StockMapper stock, Supply supply, RxWorkflow rx) {
        this.access = access;
        this.request = request;
        this.pharmacy = pharmacy;
        this.stock = stock;
        this.supply = supply;
        this.rx = rx;
    }

    private Actor actor() {
        return access.current(request);
    }

    private Actor permitted(String key){
        Actor a=actor();
        policy.guard(a,key);
        return a;
    }

    private RestBean<Object> ok(Object x) {
        return new RestBean<>(x);
    }

    @GetMapping("/visits/{id}/orders/{line}/pharmacy")
    public RestBean<List<RxWorkflow.Trace>> rxTrace(@PathVariable long id, @PathVariable long line) {
        return new RestBean<>(rx.trace(actor(), id, line));
    }

    @PostMapping("/drugs")
    RestBean<Object> drug(@RequestBody DrugMapper.DrugDraft d) {
        return ok(pharmacy.create(permitted("DRUG_CREATE"), d));
    }

    @PutMapping("/stock/{id}/threshold")
    RestBean<Object> threshold(@PathVariable int id, @RequestBody DrugMapper.Threshold value) {
        pharmacy.threshold(actor(), id, value);
        return ok(id);
    }

    @PostMapping("/stock/{id}")
    RestBean<Object> change(@PathVariable int id, @RequestBody StockChange c) {
        pharmacy.adjust(permitted("STOCK_ADJUST"), id, c);
        return ok(id);
    }

    @GetMapping("/stock/{id}/batches")
    RestBean<List<StockMapper.Batch>> batches(@PathVariable int id) {
        return new RestBean<>(pharmacy.batches(actor(), id));
    }

    @GetMapping("/stock/suppliers")
    public RestBean<List<SupplyMapper.Supplier>> suppliers() {
        return new RestBean<>(supply.suppliers(actor()));
    }

    @PostMapping("/stock/suppliers")
    public RestBean<Long> addSupplier(@RequestBody Supply.SupplierForm form) {
        return new RestBean<>(supply.saveSupplier(actor(), null, form));
    }

    @PutMapping("/stock/suppliers/{id}")
    public RestBean<Long> supplier(@PathVariable long id, @RequestBody Supply.SupplierForm form) {
        return new RestBean<>(supply.saveSupplier(actor(), id, form));
    }

    @GetMapping("/stock/purchases")
    public RestBean<Supply.Page<Supply.Order>> purchases(@RequestParam(defaultValue = "") String state,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size) {
        return new RestBean<>(supply.purchases(actor(), state, q, page, size));
    }

    @PostMapping("/stock/purchases")
    public RestBean<Long> purchase(@RequestBody Supply.PurchaseForm form) {
        return new RestBean<>(supply.purchase(permitted("PURCHASE"), form));
    }

    @GetMapping("/stock/approvals")
    public RestBean<Supply.Page<Supply.Order>> approvals(@RequestParam(defaultValue = "AWAITING") String state,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size) {
        return new RestBean<>(supply.approvals(actor(), state, q, page, size));
    }

    @PostMapping("/stock/approvals/{id}")
    public RestBean<Long> decide(@PathVariable long id, @RequestBody Supply.Review review) {
        supply.decide(permitted("PURCHASE_REVIEW"), id, review);
        return new RestBean<>(id);
    }

    @PostMapping("/stock/purchases/{id}/receive")
    public RestBean<Long> receive(@PathVariable long id, @RequestBody Supply.Decision decision) {
        supply.receive(actor(), id, decision);
        return new RestBean<>(id);
    }

    @PostMapping("/stock/purchases/{id}/cancel")
    public RestBean<Long> cancel(@PathVariable long id, @RequestBody Supply.Decision decision) {
        supply.cancel(actor(), id, decision);
        return new RestBean<>(id);
    }

    @PostMapping("/stock/{id}/count")
    public RestBean<Integer> count(@PathVariable int id, @RequestBody Supply.CountForm form) {
        return new RestBean<>(supply.count(actor(), id, form));
    }

    @GetMapping("/stock/counts")
    public RestBean<Supply.Page<SupplyMapper.Count>> counts(@RequestParam(defaultValue = "false") boolean changed,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size) {
        return new RestBean<>(supply.counts(actor(), changed, q, page, size));
    }

    @GetMapping("/stock/expiry")
    public RestBean<List<SupplyMapper.Alert>> expiry(@RequestParam(defaultValue = "30") int days) {
        return new RestBean<>(supply.expiry(actor(), days));
    }

    public record MovementLine(@com.fasterxml.jackson.annotation.JsonUnwrapped StockMapper.History movement,
            List<StockMapper.Breakdown> batches) {}

    @GetMapping("/movements")
    @Transactional(readOnly = true)
    public RestBean<List<MovementLine>> movements() {
        actor().require(PHARMACY);
        var moves = stock.movements();
        var parts = new HashMap<Long, List<StockMapper.Breakdown>>();
        if (!moves.isEmpty()) {
            for (var portion : stock.details(moves.stream().map(StockMapper.History::id).toList())) {
                parts.computeIfAbsent(portion.movementId(), key -> new ArrayList<>()).add(portion);
            }
        }
        return new RestBean<>(moves.stream()
                        .map(m -> new MovementLine(m, parts.getOrDefault(m.id(), List.of())))
                        .toList());
    }
}

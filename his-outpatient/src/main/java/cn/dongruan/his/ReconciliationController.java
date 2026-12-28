package cn.dongruan.his;

import cn.dongruan.his.common.*;
import cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.ReconciliationMapper.Entry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/receipts/reconciliations")
public class ReconciliationController {
    private final Access access;
    private final LedgerMapper ledger;
    private final SubmissionMapper submissions;
    private final ReconciliationMapper archive;
    private final AuditMapper audit;

    public ReconciliationController(Access access, LedgerMapper ledger, SubmissionMapper submissions,
            ReconciliationMapper archive, AuditMapper audit) {
        this.access = access;
        this.ledger = ledger;
        this.submissions = submissions;
        this.archive = archive;
        this.audit = audit;
    }

    public record Request(LocalDate day, String scope, Long previousId, List<Long> ids,
            Long countedFen, String note, String requestKey) {}
    public record Result(long id, LocalDate day, String actor, int lines, int paymentCount, int refundCount,
            long paidFen, long refundedFen, long cashFen, long countedFen, long differenceFen, String note,
            LocalDateTime savedAt) {
        static Result from(Entry e) {
            return new Result(e.id(), e.day(), e.actor(), e.lines(), e.paymentCount(), e.refundCount(),
                    e.paidFen(), e.refundedFen(), e.cashFen(), e.countedFen(), e.countedFen()-e.cashFen(),
                    e.note(), e.savedAt());
        }
    }

    private String scope(Actor actor, String scope) {
        actor.require(Role.REG);
        if ("ALL".equals(scope)) return "*";
        if ("MINE".equals(scope)) return actor.account();
        if ("ORIGIN".equals(scope) && actor.role() == Role.REG) return "origin:" + actor.account();
        throw new Fault(400, "请选择有效的交班范围");
    }

    // Refunds always stay on their actual settlement day. Only attribution changes.
    // Read the original transaction even when it was paid on a previous day.
    private static boolean included(Receipt r, String scope, Actor actor) {
        if ("ALL".equals(scope)) return true;
        String handler = "ORIGIN".equals(scope) && r.amount() < 0 ? r.sourceActor() : r.actor();
        return handler != null && handler.endsWith(" · " + actor.account());
    }

    @GetMapping
    public RestBean<List<Result>> history(HttpServletRequest request, @RequestParam LocalDate day,
            @RequestParam String scope) {
        String key = scope(access.current(request), scope);
        return new RestBean<>(archive.latest(day, key).stream().map(Result::from).toList());
    }

    @PostMapping
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestBean<Result> save(HttpServletRequest request, @RequestBody Request body) {
        Actor actor = access.current(request);
        if (actor.role() != Role.REG) throw new Fault(403, "请由挂号收费员使用本人工号确认交班");
        String scopeKey = scope(actor, body.scope());
        LocalDate day = body.day();
        String key = body.requestKey();
        String note = body.note() == null ? "" : body.note().strip();
        if (day == null || day.isAfter(LocalDate.now()) || day.isBefore(LocalDate.of(1900,1,1))
                || body.ids() == null || body.ids().contains(null) || body.previousId() == null
                || body.previousId() < 0 || body.countedFen() == null
                || body.countedFen() < -999999999999L || body.countedFen() > 999999999999L
                || note.length() > 160 || key == null || !key.matches("[a-zA-Z0-9_-]{8,80}"))
            throw new Fault(400, "请检查核对日期、实点金额与说明");

        // Successful receipts never change. Matching every ID also catches a late payment
        // of an older pending trade whose numeric ID is below the latest settled trade.
        submissions.gate();
        String ids = body.ids().stream().map(String::valueOf).collect(Collectors.joining(","));
        Entry repeated = archive.byRequest(actor.account(), key);
        if (repeated != null) {
            if (!repeated.day().equals(day) || !repeated.scopeKey().equals(scopeKey)
                    || repeated.previousId()!=body.previousId() || repeated.countedFen()!=body.countedFen()
                    || !repeated.note().equals(note) || !repeated.ledgerIds().equals(ids))
                throw new Fault(409,"该提交编号已用于另一份交班记录，请刷新后核对");
            return new RestBean<>(Result.from(repeated));
        }
        var prior = archive.latest(day, scopeKey);
        if ((prior.isEmpty() ? 0L : prior.get(0).id()) != body.previousId())
            throw new Fault(409,"已有新的交班记录，请重新打开日结核对");
        var rows = ledger.ledger(day.atStartOfDay(), day.plusDays(1).atStartOfDay()).stream()
                .filter(r -> included(r, body.scope(), actor)).toList();
        if (!rows.stream().map(Receipt::id).toList().equals(body.ids()))
            throw new Fault(409,"收退款流水有变化，请重新打开日结核对");
        if (rows.isEmpty()) throw new Fault(400,"当前范围没有可核对的流水");
        Set<String> payments = new HashSet<>();
        long paid = 0, refunded = 0, cash = 0;
        int returns = 0;
        for (var r : rows) {
            if (r.amount() < 0) {
                refunded -= r.amount();
                returns++;
            } else {
                payments.add(r.bundleNo() == null ? "#" + r.id() : r.bundleNo());
                paid += r.amount();
            }
            if ("CASH".equals(r.payChannel())) cash += r.amount();
        }
        if (body.countedFen() != cash && note.isBlank()) throw new Fault(400, "有现金差异，请填写复核说明");
        var now = LocalDateTime.now().withNano(0);
        archive.insert(new Entry(0,day,scopeKey,actor.account(),actor.signature(),body.previousId(),ids,rows.size(),
                payments.size(),returns,paid,refunded,cash,body.countedFen(),note,now),key);
        Entry record = archive.byRequest(actor.account(),key);
        audit.event(null,actor.signature(),"交班核对 #" + record.id() + " · " + day
                + ("*".equals(scopeKey) ? " 全院" : "MINE".equals(body.scope()) ? " 本人经办" : " 原收款工号")
                + (cash == body.countedFen() ? " · 账实相符":" · 有差异"),now);
        return new RestBean<>(Result.from(record));
    }
}

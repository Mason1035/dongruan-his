package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import static cn.dongruan.his.MockGateway.number;
import cn.dongruan.his.common.SubmissionMapper;
import cn.dongruan.his.common.PaymentMapper;
import cn.dongruan.his.common.PaymentMapper.Trade;
import cn.dongruan.his.common.RegisterMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * One payment covers a registration or one visit’s selected unpaid items.
 * The database keeps the settlement record. Short-lived checkout capabilities,
 * admission drafts and the one-time ticket never enter the financial ledger.
 */
@Service
public class PaymentService {
    public record Start(String requestKey, String channel, Registration registration, Long registerId,
            Long orderId, List<Long> orderIds, AppointmentService.Move exchange) {}
    // Only the initiating session can recover the appointment time. The scan wallet stays anonymous.
    public record BookingTime(LocalDate day, String slot) {}
    public record Checkout(Trade trade, long remainingSeconds, String scanKey, BookingTime bookingTime) {}
    public record Wallet(String suffix, String channel, int amount, String state, long remainingSeconds) {}
    public record Page(List<Trade> rows, boolean hasNext) {}

    private record Context(Access.Session owner, Start request, String digest, String capability, LocalDateTime discardAt,
            AtomicReference<RegistrationService.Ticket> ticket, AtomicBoolean committed) {}

    private record
            Quote(String label, String method, int amount, Doctor doctor, List<VisitService.Charge> charges, AppointmentService.Exchange exchange) {}

    private final Map<String, Context> checkouts = new ConcurrentHashMap<>();
    private final Access access;
    private final AppointmentService appointments;
    private final SubmissionMapper submissions;
    private final PaymentMapper payments;
    private final VisitService service;
    private final RegistrationService registration;
    private final RegisterMapper visits;
    private final MockGateway gateway;

    public PaymentService(Access access, SubmissionMapper submissions, PaymentMapper payments,
            VisitService service, RegistrationService registration, RegisterMapper visits, MockGateway gateway, AppointmentService appointments) {
        this.appointments = appointments;
        this.access = access;
        this.submissions = submissions;
        this.payments = payments;
        this.service = service;
        this.registration = registration;
        this.visits = visits;
        this.gateway = gateway;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now().withNano(0);
    }

    private static long seconds(Trade t) {
        return "PENDING".equals(t.payState()) ? Math.max(0, Duration.between(now(), t.expiresAt()).toSeconds())
                                                : 0;
    }

    private static Checkout view(Context c, Trade t) {
        boolean pending = "PENDING".equals(t.payState());
        Registration draft = c.request().registration();
        BookingTime timing = pending && draft != null
                ? new BookingTime(draft.day(), AppointmentService.slot(draft))
                : null;
        var move = c.request().exchange();
        if (pending && move != null) timing = new BookingTime(move.day(),move.slot());
        return new Checkout(t, seconds(t), pending ? c.capability() : null, timing);
    }

    private static Wallet wallet(Trade t) {
        return new Wallet(t.tradeNo().substring(t.tradeNo().length() - 8), t.payChannel(), t.amount(),
                t.payState(), seconds(t));
    }

    private Context owner(Access.Session session, String no) {
        Context c = checkouts.get(no);
        if (c == null || !c.owner().equals(session))
            throw new Fault(404, "支付单已关闭或不属于本次登录，请核对流水");
        return c;
    }

    private String fromLink(String token) {
        String key = required(token, 90, "模拟付款凭证");
        int split = key.indexOf('.');
        String no = split > 0 ? key.substring(0, split) : "";
        Context c = checkouts.get(no);
        if (c == null || !key.equals(c.capability()) || !access.active(c.owner()))
            throw new Fault(404, "模拟付款码无效或已失效");
        return no;
    }

    private Quote quote(Actor a, Start request, String digest) {
        if (request.exchange()!=null) {
            if (request.registration()!=null || request.orderId()!=null || request.orderIds()!=null
                    || request.registerId()==null || request.registerId()<=0)
                throw new Fault(400,"改约补差必须对应一条有效预约");
            var exchange = appointments.quoteExchange(a,request.registerId(),request.exchange());
            check(exchange.difference()>0, "本次改约无需补差，请返回预约页确认");
            return new Quote("改约补差 · "+exchange.target().department()+" · "+exchange.target().name(),
                    "改约补差",exchange.difference(),null,null,exchange);
        }
        if (request.registration() != null) {
            if (request.registerId() != null || request.orderId() != null || request.orderIds() != null)
                throw new Fault(400, "每张支付单只能对应一笔业务");
            Doctor doctor = registration.registrationQuote(a, request.registration(), digest);
            return new Quote("挂号费 · " + doctor.department() + " · " + doctor.name(), "挂号收款", doctor.fee(),
                    doctor, null, null);
        }
        if (request.registerId() == null || request.registerId() <= 0
                || (request.orderId() == null) == (request.orderIds() == null))
            throw new Fault(400, "请选择同一次就诊的待缴项目");
        var ids = request.orderIds() == null ? List.of(request.orderId()) : request.orderIds();
        if (ids.isEmpty() || ids.size() > 20 || ids.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(ids).size() != ids.size())
            throw new Fault(400, "每次可选 1 至 20 项，不能重复");
        var lines = service.quoteItems(a, request.registerId(), ids);
        long total = lines.stream().mapToLong(line -> line.order().amount()).sum();
        check(total > 0 && total <= Integer.MAX_VALUE, "项目金额超出范围，请分开支付");
        return new Quote(lines.size() == 1 ? itemLabel(lines.get(0).order()) : summary(lines.size()),
                a.role() == PATIENT ? "患者缴费" : "窗口收款", (int) total, null, lines, null);
    }

    private static String itemLabel(Item item) {
        return item.itemName + " × " + item.quantity;
    }
    private static String summary(int count) {
        return "门诊合并缴费 · " + count + " 项";
    }
    // The group is a checkout view, never an extra ledger entry. Each underlying
    // trade remains individually refundable and carries the group prefix.
    private Trade readTrade(String no, boolean lock) {
        if (!no.startsWith("GP"))
            return found(lock ? payments.lock(no) : payments.get(no));
        List<Trade> items = lock ? payments.lockParts(no) : payments.parts(no);
        check(items.size() >= 2, "未找到合并支付单");
        Trade first = items.get(0);
        check(items.stream().allMatch(line
                      -> line.registerId() == first.registerId() && first.payState().equals(line.payState())
                              && first.payChannel().equals(line.payChannel())),
                "合并单状态异常，请到窗口核对流水");
        String gatewayNo = first.gatewayNo();
        if (gatewayNo != null && gatewayNo.endsWith("-01"))
            gatewayNo = gatewayNo.substring(0, gatewayNo.length() - 3);
        return new Trade(no, first.registerId(), -1, items.stream().mapToInt(Trade::amount).sum(), first.method(),
                first.actor(), first.payChannel(), first.payState(), gatewayNo, null, summary(items.size()),
                first.reason(), first.issuedAt(), first.expiresAt(), first.createdAt(), no);
    }

    private static String suffix(int pos) {
        return "-" + (pos < 10 ? "0" : "") + pos;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Checkout open(Access.Session session, Start request) {
        Actor a = session.actor();
        a.require(REG, PATIENT);
        String key = required(request.requestKey(), 80, "请求编号");
        if (!key.matches("[a-zA-Z0-9_-]{8,80}"))
            throw new Fault(400, "请求编号格式有误");
        String channel = required(request.channel(), 16, "支付方式");
        if (!Set.of("WECHAT", "ALIPAY", "CASH").contains(channel))
            throw new Fault(400, "暂不支持该模拟支付方式");
        if ("CASH".equals(channel))
            a.require(REG);
        // Strip the number before checkout retention, including on retries and existing-card payments.
        String digest = registration.newCardDigest(a, request.registration());
        if (request.registration() != null)
            request = new Start(request.requestKey(), channel, request.registration().withoutNumber(),
                    request.registerId(),request.orderId(),request.orderIds(),request.exchange());
        // Hold the admission gate while opening and settling. The unique key and
        // unique active_order constraint also protect the database boundary.
        submissions.gate();
        if (!access.active(session))
            throw new Fault(401, "登录已结束，请重新登录");
        payments.expire(now());
        Trade previous = payments.byRequest(key);
        if (previous != null) {
            String parent = payments.parent(previous.tradeNo());
            if (parent != null)
                previous = readTrade(parent, false);
            Context c = owner(session, previous.tradeNo());
            check(c.request().equals(request) && Objects.equals(c.digest(), digest), "请求编号已用于其他支付内容，请返回重新选择");
            return view(c, previous);
        }
        Quote q = quote(a, request, digest);
        check(q.amount() > 0, "项目金额无效");
        var lines = q.charges();
        boolean bundle = lines != null && lines.size() > 1;
        if (lines != null)
            for (var line : lines)
                check(payments.pending(line.order().id) == 0, "此项目正在支付，请在原收银台完成或取消后重试");
        LocalDateTime issued = now();
        LocalDateTime expiry = appointments.checkoutDeadline(a, request.registration(), request.exchange(),
                issued.plusMinutes(5));
        check(expiry.isAfter(issued), "号源保留时间已过，请重新选择");
        String no = bundle ? number("GP").substring(0, 32) : number("DR");
        String capability = "CASH".equals(channel) ? null : no + "." + number("");
        for (int i = 0; i < (lines == null ? 1 : lines.size()); i++) {
            Item item = lines == null ? null : lines.get(i).order();
            String lineNo = bundle ? no + suffix(i + 1) : no;
            Trade line = new Trade(lineNo, request.registerId() == null ? 0 : request.registerId(), item == null ? 0 : item.id,
                    item == null ? q.amount() : item.amount(), q.method(), a.signature(), channel, "PENDING", null,
                    null, item == null ? q.label() : itemLabel(item), null, issued, expiry, issued, bundle ? no : null);
            payments.start(line, i == 0 ? key : null, item == null ? null : item.id);
            if (bundle)
                payments.group(lineNo, no, item.id);
        }
        Trade t = readTrade(no, false);
        Context c = new Context(session, request, digest, capability, expiry.plusMinutes(5), new AtomicReference<>(), new AtomicBoolean());
        checkouts.put(no, c);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED)
                    c.committed().set(true);
                else
                    checkouts.remove(no, c);
            }
        });
        return view(c, t);
    }

    private Trade current(String no) {
        Trade t = readTrade(no, false);
        if ("PENDING".equals(t.payState()) && !t.expiresAt().isAfter(now())) {
            payments.expire(now());
            return readTrade(no, false);
        }
        return t;
    }

    public Checkout status(Access.Session session, String no) {
        return view(owner(session, no), current(no));
    }

    public Wallet inspect(String token) {
        return wallet(current(fromLink(token)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Checkout simulate(Access.Session session, String no, String decision) {
        Context c = owner(session, no);
        return view(c, decide(no, c, decision, false));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Wallet scan(String token, String decision) {
        String no = fromLink(token);
        return wallet(decide(no, found(checkouts.get(no)), decision, false));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Checkout cancel(Access.Session session, String no) {
        Context c = owner(session, no);
        return view(c, decide(no, c, null, true));
    }

    private Trade decide(String no, Context c, String decision, boolean cancel) {
        submissions.gate();
        Trade t = readTrade(no, true);
        // A lost response, repeated QR scan or simultaneous browser click replays the first result.
        if (!"PENDING".equals(t.payState()))
            return t;
        if (!t.expiresAt().isAfter(now()))
            return finish(t, "EXPIRED", null, t.registerId(), "支付单超时，未收款");
        if (cancel || !access.active(c.owner()))
            return finish(t, "CANCELLED", null, t.registerId(), "已取消支付，未收款");
        return notify(t, c, gateway.capture(t, decision));
    }

    // No public webhook trusts a caller-supplied amount, order state or gateway number.
    private Trade notify(Trade t, Context c, MockGateway.Notification result) {
        check(t.tradeNo().equals(result.tradeNo()) && t.payChannel().equals(result.channel())
                        && result.amount() == t.amount() && !result.gatewayNo().isBlank(),
                "模拟支付回执不匹配");
        if (!result.accepted())
            return finish(t, "FAILED", result.gatewayNo(), t.registerId(), "模拟渠道拒付，未收款");
        Actor actor = c.owner().actor();
        Quote q;
        try {
            // Another checkout may have used the last quota, or a doctor may have voided this item.
            q = quote(actor, c.request(), c.digest());
            check(q.amount() == result.amount(), "项目金额已变化，请重新结算");
        } catch (Fault ex) {
            return finish(t, "FAILED", result.gatewayNo(), t.registerId(), ex.getMessage());
        }

        long id = t.registerId();
        if (q.doctor() != null || q.exchange()!=null) {
            var ticket = q.exchange()!=null
                    ? new RegistrationService.Ticket(appointments.exchange(actor,q.exchange()),"")
                    : registration.admit(actor, c.request().registration(), q.doctor(), c.digest());
            id = ticket.visit().id;
            c.ticket().set(ticket);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED)
                        c.ticket().compareAndSet(ticket, null);
                }
            });
        } else {
            for (var charge : q.charges()) service.collect(actor, charge, t.method());
        }
        return finish(t, "SUCCESS", result.gatewayNo(), id, null);
    }

    private Trade finish(Trade t, String state, String gateway, long id, String reason) {
        List<Trade> parts = t.orderId() == -1 ? payments.parts(t.tradeNo()) : List.of(t);
        LocalDateTime settled = now();
        for (int i = 0; i < parts.size(); i++) {
            String reference = gateway != null && parts.size() > 1 ? gateway + suffix(i + 1) : gateway;
            check(payments.resolve(parts.get(i).tradeNo(), state, reference, id, reason, settled) == 1,
                    "支付单已更新，请查询最新状态");
        }
        return readTrade(t.tradeNo(), false);
    }

    public RegistrationService.Ticket claimTicket(Access.Session session, String no) {
        Context c = owner(session, no);
        Trade t = readTrade(no, false);
        check(t.orderId() == 0 && "SUCCESS".equals(t.payState()), "请完成挂号支付后再领取凭证");
        var first = c.ticket().getAndSet(null);
        return first != null ? first : new RegistrationService.Ticket(found(visits.get(t.registerId())), "");
    }

    public Page list(Actor actor, LocalDate day, int page, String term, String channel, String state, String timeBasis) {
        actor.require(REG);
        if (page < 1 || page > 10000)
            throw new Fault(400, "页码无效");
        if (!Set.of("", "WECHAT", "ALIPAY", "CASH", "LEGACY").contains(channel)
                || !Set.of("", "PENDING", "SUCCESS", "FAILED", "EXPIRED", "CANCELLED", "REFUND").contains(state))
            throw new Fault(400, "请检查支付渠道和交易状态");
        boolean settled = "SETTLED".equals(timeBasis);
        if ((!settled && !"ISSUED".equals(timeBasis)) ||
                (settled && !Set.of("", "SUCCESS", "REFUND").contains(state)))
            throw new Fault(400, "按收退款发生日只可查询已收款或已退款的明细");
        var rows = payments.attempts(day.atStartOfDay(), day.plusDays(1).atStartOfDay(), (page - 1) * 12, 13,
                clean(term, 80, "查询条件").toUpperCase(Locale.ROOT), channel, state, settled);
        return new Page(rows.subList(0, Math.min(12, rows.size())), rows.size() > 12);
    }

    private void release(String no, Context context, LocalDateTime time) {
        // A successful payment is immutable even when confirmation races a logout.
        payments.abandon(no, time);
        checkouts.remove(no, context);
    }

    public void detach(Access.Session session) {
        if (session == null)
            return;
        LocalDateTime time = now();
        checkouts.forEach((no, c) -> {
            if (c.owner().equals(session))
                release(no, c, time);
        });
    }

    public void expire() {
        LocalDateTime time = now();
        payments.expire(time);
        checkouts.forEach((no, c) -> {
            // The maintenance connection cannot see a session created in an open transaction.
            if (!c.committed().get())
                return;
            if (c.discardAt().isBefore(time))
                checkouts.remove(no, c);
            else if (!access.active(c.owner()))
                release(no, c, time);
        });
    }
}

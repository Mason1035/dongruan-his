package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.common.*;
import cn.dongruan.his.common.PaymentMapper.Trade;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundService {
    private final PaymentMapper payments;
    private final LedgerMapper ledger;
    private final MockGateway gateway;

    public RefundService(PaymentMapper payments, LedgerMapper ledger, MockGateway gateway) {
        this.payments = payments;
        this.ledger = ledger;
        this.gateway = gateway;
    }

    // Always called after locking the visit. Old orders reverse just once.
    // Registration can have several top-ups and partial credits across channels.
    @Transactional(propagation = Propagation.MANDATORY)
    public void reverse(Actor actor, long visitId, long orderId, String reason) {
        if (orderId == 0) {
            var lines = ledger.receipts(visitId);
            int remaining = lines.stream().filter(r -> r.orderId() == 0).mapToInt(Receipt::amount).sum();
            check(remaining > 0, "未找到可退款的挂号费");
            registration(actor, visitId, remaining, remaining, reason);
            return;
        }
        Receipt paid = ledger.receipts(visitId).stream()
                .filter(r -> r.orderId() == orderId && r.amount() > 0)
                .findFirst().orElseThrow(() -> new Fault(409, "找不到原收款流水"));
        credit(actor, paid, paid.amount(), false, reason);
    }

    private static String reference(Receipt paid) {
        return paid.tradeNo() != null ? paid.tradeNo() : "LEGACY-" + paid.id();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registration(Actor actor, long id, int expected, int amount, String reason) {
        var rows = ledger.receipts(id).stream().filter(r -> r.orderId() == 0).toList();
        check(rows.stream().mapToInt(Receipt::amount).sum() == expected && amount > 0 && amount <= expected,
                "挂号流水与应退金额不符，请联系收费窗口");
        int due = amount;
        for (Receipt source : rows) {
            if (source.amount() <= 0) continue;
            int remaining = source.amount() + rows.stream()
                    .filter(r -> r.amount() < 0 && reference(source).equals(r.originalNo()))
                    .mapToInt(Receipt::amount).sum();
            check(remaining >= 0, "退款记录异常，请核对流水");
            if (remaining == 0) continue;
            int part = Math.min(due, remaining);
            credit(actor, source, part, part < source.amount(), reason);
            due -= part;
            if (due == 0) return;
        }
        throw new Fault(409, "原收款余额不足，挂号未变更");
    }

    private void credit(Actor actor, Receipt paid, int amount, boolean partial, String reason) {
        String refundNo = MockGateway.number("RF");
        var result = partial ? gateway.reverse(paid, refundNo, amount) : gateway.reverse(paid, refundNo);
        check(result.accepted() && refundNo.equals(result.tradeNo()) && result.amount() == -amount
                && paid.payChannel().equals(result.channel()), "模拟退款未完成，业务未变更");
        LocalDateTime now = LocalDateTime.now();
        payments.refund(new Trade(refundNo, paid.registerId(), paid.orderId(), result.amount(), reason,
                actor.signature(), result.channel(), "SUCCESS", result.gatewayNo(),
                partial ? null : reference(paid), reason, null, now, null, now, paid.bundleNo()));
        if (partial) payments.credit(refundNo, reference(paid));
    }
}

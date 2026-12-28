package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.common.PaymentMapper.Trade;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * A local wallet simulator. Only a decision crosses the browser boundary.
 * Trade number, amount and channel come from the server's locked order.
 */
@Component
public class MockGateway {
    public record Notification(String tradeNo, String channel, int amount, String gatewayNo, boolean accepted) {}

    static String number(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "");
    }

    public Notification capture(Trade bill, String decision) {
        if (decision == null || !Set.of("SUCCESS", "FAILED").contains(decision))
            throw new Fault(400, "请选择模拟支付成功或失败");
        return new Notification(bill.tradeNo(), bill.payChannel(), bill.amount(), number("SIM"),
                "SUCCESS".equals(decision));
    }

    public Notification reverse(Receipt source, String refundNo) {
        return reverse(source, refundNo, source.amount());
    }

    public Notification reverse(Receipt source, String refundNo, int amount) {
        check(amount > 0 && amount <= source.amount(), "退款金额无效");
        return new Notification(refundNo, source.payChannel(), -amount, number("BACK"), true);
    }
}

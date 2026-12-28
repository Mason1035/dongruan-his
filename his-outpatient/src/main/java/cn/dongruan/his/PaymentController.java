package cn.dongruan.his;

import static cn.dongruan.his.PaymentService.*;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PaymentController {
    public record Result(String result) {}
    public record Scan(String token, String result) {}

    private final Access access;
    private final PaymentService service;
    private final HttpServletRequest request;

    public PaymentController(Access access, PaymentService service, HttpServletRequest request) {
        this.access = access;
        this.service = service;
        this.request = request;
    }

    @PostMapping("/payments")
    RestBean<Checkout> open(@RequestBody Start start) {
        var session = access.session(request);
        access.limit("pay:" + session.id(), 40);
        return new RestBean<>(service.open(session, start));
    }

    @GetMapping("/payments")
    RestBean<Page> list(@RequestParam LocalDate day, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "") String term, @RequestParam(defaultValue = "") String channel,
            @RequestParam(defaultValue = "") String state,
            @RequestParam(defaultValue = "ISSUED") String timeBasis) {
        return new RestBean<>(service.list(access.current(request), day, page, term, channel, state, timeBasis));
    }

    @GetMapping("/payments/{no}")
    RestBean<Checkout> query(@PathVariable String no) {
        return new RestBean<>(service.status(access.session(request), no));
    }

    @PostMapping("/payments/{no}/cancel")
    RestBean<Checkout> cancel(@PathVariable String no) {
        return new RestBean<>(service.cancel(access.session(request), no));
    }

    @PostMapping("/payments/{no}/simulate")
    RestBean<Checkout> pay(@PathVariable String no, @RequestBody Result decision) {
        return new RestBean<>(service.simulate(access.session(request), no, decision.result()));
    }

    @PostMapping("/payments/{no}/ticket")
    RestBean<RegistrationService.Ticket> ticket(@PathVariable String no) {
        return new RestBean<>(service.claimTicket(access.session(request), no));
    }

    // Opaque capabilities are passed in the body, never in HTTP paths or query strings.
    @PostMapping("/simulator/inspect")
    RestBean<Wallet> inspect(@RequestBody Scan scan) {
        access.limit("inspect:" + request.getRemoteAddr(), 180);
        return new RestBean<>(service.inspect(scan.token()));
    }

    @PostMapping("/simulator/submit")
    RestBean<Wallet> submit(@RequestBody Scan scan) {
        access.limit("wallet:" + request.getRemoteAddr(), 60);
        return new RestBean<>(service.scan(scan.token(), scan.result()));
    }
}

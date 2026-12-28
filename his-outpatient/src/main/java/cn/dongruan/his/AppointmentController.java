package cn.dongruan.his;

import cn.dongruan.his.common.*;
import cn.dongruan.his.common.Domain.Visit;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/appointments")
public class AppointmentController {
    private final AppointmentService appointments;
    private final Access access;
    private final HttpServletRequest request;

    AppointmentController(AppointmentService appointments, Access access, HttpServletRequest request) {
        this.appointments = appointments;
        this.access = access;
        this.request = request;
    }

    public record Revision(int revision) {}

    @PutMapping("/closure")
    RestBean<AppointmentService.ClosureResult> closure(@RequestBody AppointmentService.ChangeOfClinic command) {
        return new RestBean<>(appointments.closure(access.current(request),command));
    }

    @GetMapping("/waitlist")
    RestBean<List<BookingPool.Ticket>> waitlist() {
        return new RestBean<>(appointments.tickets(access.current(request)));
    }

    @PostMapping("/waitlist")
    RestBean<BookingPool.Ticket> join(@RequestBody AppointmentService.RequestSlot slot) {
        return new RestBean<>(appointments.join(access.current(request),slot));
    }

    @DeleteMapping("/waitlist/{id}")
    RestBean<Boolean> leave(@PathVariable long id) {
        appointments.leave(access.current(request),id);
        return new RestBean<>(true);
    }

    @GetMapping("/week")
    RestBean<List<AppointmentService.DayPlan>> week(@RequestParam(required = false) Long move) {
        access.limit("week:" + request.getRemoteAddr(), 120);
        return new RestBean<>(appointments.week(move == null ? null : access.current(request), move));
    }

    @PostMapping("/{id}/check-in")
    RestBean<Visit> checkIn(@PathVariable long id, @RequestBody Revision input) {
        return new RestBean<>(appointments.checkIn(access.current(request), id, input.revision()));
    }

    @PutMapping("/{id}/reschedule")
    RestBean<Visit> reschedule(@PathVariable long id, @RequestBody AppointmentService.Move input) {
        return new RestBean<>(appointments.reschedule(access.current(request), id, input));
    }
}

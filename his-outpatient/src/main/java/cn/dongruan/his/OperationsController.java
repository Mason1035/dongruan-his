package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.Role.MANAGER;
import static cn.dongruan.his.OperationsMapper.*;
import cn.dongruan.his.common.Domain.Fault;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class OperationsController {
    private final Access access;
    private final OperationsMapper reports;
    private final OperationsBoard board;

    public OperationsController(Access access, OperationsMapper reports, OperationsBoard board) {
        this.board = board;
        this.access = access;
        this.reports = reports;
    }

    public record Department(int id, String name, long visits, long arrived, long completed, long waiting) {}
    public record Doctor(int id, String name, String department, long visits, long arrived, long started,
            long completed, long waiting, BigDecimal avgWaitMinutes) {}
    public record Exceptions(long failed, long expired, long cancelled, long pending, long refunds,
            long unmatchedRefunds) {}
    public record Hour(int hour, long arrived, long started, long grossFen, long refundFen, long netFen) {}
    public record Report(LocalDate day, long visits, long arrived, long noShows, long booked, long waiting,
            long inVisit, long completed, long cancelled, BigDecimal arrivalRate, BigDecimal noShowRate,
            BigDecimal avgWaitMinutes, long waitSamples, long grossFen, long refundFen, long netFen,
            List<Department> departments, List<Doctor> doctors, List<DrugUsage> drugs,
            Exceptions exceptions, Audit audit, List<Hour> hourly) {}

    static BigDecimal ratio(long numerator, long denominator) {
        return denominator == 0 ? null
                : BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static Department department(List<Workload> rows) {
        var head = rows.get(0);
        return new Department(head.departmentId(), head.department(), rows.stream().mapToLong(Workload::visits).sum(),
                rows.stream().mapToLong(Workload::arrived).sum(), rows.stream().mapToLong(Workload::completed).sum(),
                rows.stream().mapToLong(Workload::waiting).sum());
    }

    private static List<Hour> hourly(List<VisitHour> visits, List<CashHour> cash) {
        long[] arrivals = new long[24], starts = new long[24], gross = new long[24], refunds = new long[24];
        for (var row : visits) {
            if (row.arrivalHour() != null)
                arrivals[row.arrivalHour()] += row.visits();
            if (row.startHour() != null)
                starts[row.startHour()] += row.visits();
        }
        for (var row : cash) {
            gross[row.hour()] = row.grossFen();
            refunds[row.hour()] = row.refundFen();
        }
        return IntStream.range(0, 24)
                .mapToObj(h -> new Hour(h, arrivals[h], starts[h], gross[h], refunds[h], gross[h] - refunds[h]))
                .toList();
    }

    private void authorize(HttpServletRequest request, LocalDate day) {
        access.current(request).require(MANAGER);
        if (day.isBefore(LocalDate.of(1000, 1, 14)) || day.isAfter(LocalDate.of(9999, 12, 30)))
            throw new Fault(400, "请选择有效的统计日期");
    }

    @GetMapping("/operations/board")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RestBean<OperationsBoard.OperationsReport> board(HttpServletRequest request, @RequestParam LocalDate day) {
        authorize(request, day);
        return new RestBean<>(board.on(day));
    }

    @GetMapping("/operations")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RestBean<List<Report>> operations(HttpServletRequest request, @RequestParam LocalDate day) {
        authorize(request, day);
        var start = day.atStartOfDay();
        var end = start.plusDays(1);
        var rows = reports.workloads(day, day);
        var active = rows.stream().filter(w -> w.visits() > 0).toList();
        var departments = active.stream().collect(Collectors.groupingBy(Workload::departmentId)).values()
                .stream().map(OperationsController::department)
                .sorted(Comparator.comparingLong(Department::visits).reversed().thenComparingInt(Department::id))
                .toList();
        var doctors = active.stream()
                .map(w -> new Doctor(w.doctorId(), w.doctor(), w.department(), w.visits(), w.arrived(),
                        w.started(), w.completed(), w.waiting(), ratio(w.waitSeconds(), 60 * w.waitSamples())))
                .sorted(Comparator.comparingLong(Doctor::started).reversed().thenComparingInt(Doctor::id))
                .toList();
        long visits = rows.stream().mapToLong(Workload::visits).sum();
        long arrived = rows.stream().mapToLong(Workload::arrived).sum();
        long absent = rows.stream().mapToLong(Workload::noShows).sum();
        long samples = rows.stream().mapToLong(Workload::waitSamples).sum();
        long seconds = rows.stream().mapToLong(Workload::waitSeconds).sum();
        var cash = reports.cashHours(start, end);
        long gross = cash.stream().mapToLong(CashHour::grossFen).sum();
        long refunds = cash.stream().mapToLong(CashHour::refundFen).sum();
        var exceptions = new Exceptions(cash.stream().mapToLong(CashHour::failed).sum(),
                cash.stream().mapToLong(CashHour::expired).sum(), cash.stream().mapToLong(CashHour::cancelled).sum(),
                cash.stream().mapToLong(CashHour::pending).sum(), cash.stream().mapToLong(CashHour::refunds).sum(),
                cash.stream().mapToLong(CashHour::unmatchedRefunds).sum());
        return new RestBean<>(List.of(new Report(day, visits, arrived, absent,
                rows.stream().mapToLong(Workload::booked).sum(), rows.stream().mapToLong(Workload::waiting).sum(),
                rows.stream().mapToLong(Workload::inVisit).sum(), rows.stream().mapToLong(Workload::completed).sum(),
                rows.stream().mapToLong(Workload::cancelled).sum(), ratio(100 * arrived, visits),
                ratio(100 * absent, visits), ratio(seconds, 60 * samples), samples, gross, refunds, gross - refunds,
                departments, doctors, reports.drugUsage(start, end), exceptions, reports.audit(start, end),
                hourly(reports.visitHours(day, day), cash))));
    }
}

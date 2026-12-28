package cn.dongruan.his;

import static cn.dongruan.his.OperationsController.ratio;
import static cn.dongruan.his.OperationsBoardMapper.*;

import cn.dongruan.his.OperationsMapper.Workload;
import cn.dongruan.his.drugstore.DrugMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Seven hospital calendar days ending on the selected date. The controller holds a read-only snapshot. */
@Service
public class OperationsBoard {
    private final OperationsMapper operations;
    private final OperationsBoardMapper mapper;
    private final DrugMapper inventory;

    public OperationsBoard(OperationsMapper operations, OperationsBoardMapper mapper, DrugMapper inventory) {
        this.operations = operations;
        this.mapper = mapper;
        this.inventory = inventory;
    }

    public record Summary(long totalVisits, long finishedVisits, long scheduledVisits, long arrivedVisits,
            long noShowVisits, long cancelledVisits, long grossRevenueFen, long refundTotalFen, long netRevenueFen,
            long totalTransactions, BigDecimal visitDeltaPct, BigDecimal revenueDeltaPct) {}
    public record WaitBucket(String label, long count) {}
    public record WaitTime(long sampleCount, BigDecimal avgMinutes, BigDecimal p90Minutes, BigDecimal medianMinutes,
            BigDecimal maxMinutes, List<WaitBucket> buckets) {}
    public record DailyPoint(LocalDate day, long visits, long arrivedVisits, long noShowVisits, long netRevenueFen,
            BigDecimal avgWaitMinutes) {}
    public record Department(int departmentId, String departmentName, long visits, long scheduledVisits,
            long arrivedVisits, long noShowVisits, long finishedVisits, long netRevenueFen, long refundTotalFen,
            BigDecimal avgWaitMinutes) {}
    public record Doctor(int doctorId, String doctorName, String departmentName, String title, long visits,
            long finishedVisits, long scheduledVisits, long noShowVisits, BigDecimal avgWaitMinutes,
            long netRevenueFen) {}
    public record Consumption(int drugId, String drugCode, String drugName, String spec, String unit,
            long dispensedQty, long returnedQty, long netQty, long netAmountFen, int availableQty, String stockAlert) {}
    public record RefundSummary(long refundCount, long refundTotalFen, long anomalyCount, long anomalyTotalFen) {}
    public record Anomaly(String id, String category, String severity, String title, String unitName,
            LocalDateTime occurredAt, int count, long amountFen, String reason) {}
    public record OperationsReport(String title, LocalDate periodStart, LocalDate periodEnd,
            LocalDateTime generatedAt, String scopeLabel, Summary summary, WaitTime waitTime,
            List<DailyPoint> dailyTrend, List<Department> departments, List<Doctor> doctors, List<Consumption> drugs,
            RefundSummary refunds, List<Anomaly> refundAnomalies) {}

    private static WaitTime waits(List<Long> seconds) {
        int n = seconds.size();
        if (n == 0)
            return new WaitTime(0, null, null, null, null, List.of());
        long total = 0;
        long[] buckets = new long[4];
        for (long value : seconds) {
            total += value;
            buckets[value < 900 ? 0 : value < 1800 ? 1 : value < 3600 ? 2 : 3]++;
        }
        // P90 uses nearest rank. Even-size medians average the two central observations before rounding.
        int rank = (int) ((9L * n + 9) / 10);
        return new WaitTime(n, ratio(total, 60L * n), ratio(seconds.get(rank - 1), 60),
                ratio(seconds.get((n - 1) / 2) + seconds.get(n / 2), 120), ratio(seconds.get(n - 1), 60),
                List.of(new WaitBucket("不足 15 分钟", buckets[0]), new WaitBucket("15 至不足 30 分钟", buckets[1]),
                        new WaitBucket("30 至不足 60 分钟", buckets[2]), new WaitBucket("60 分钟及以上", buckets[3])));
    }

    private static List<DailyPoint> trend(LocalDate first, LocalDate last, List<Visits> visits,
            List<Settlement> settlements) {
        var counts = visits.stream().filter(v -> !v.day().isBefore(first))
                .collect(Collectors.toMap(Visits::day, v -> v));
        var cash = settlements.stream().filter(s -> !s.day().isBefore(first))
                .collect(Collectors.toMap(Settlement::day, s -> s.gross() - s.refunded()));
        if (counts.isEmpty() && cash.isEmpty())
            return List.of();
        return first.datesUntil(last.plusDays(1)).map(day -> {
            var row = counts.getOrDefault(day, new Visits(day, 0, 0, 0, 0, 0));
            return new DailyPoint(day, row.total(), row.arrived(), row.noShows(), cash.getOrDefault(day, 0L),
                    ratio(row.seconds(), 60 * row.samples()));
        }).toList();
    }

    private record Row(Workload visits, long net, long refunded) {}

    private static List<Row> byDoctor(List<Workload> visits, List<Revenue> revenue) {
        var rows = new HashMap<Integer, Row>();
        for (var v : visits)
            if (v.visits() > 0)
                rows.put(v.doctorId(), new Row(v, 0, 0));
        for (var r : revenue) {
            var row = rows.get(r.doctorId());
            var v = row != null ? row.visits() : new Workload(r.doctorId(), r.doctor(), r.title(),
                    r.departmentId(), r.department(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            rows.put(r.doctorId(), new Row(v, r.net(), r.refunded()));
        }
        return new ArrayList<>(rows.values());
    }

    private static Doctor doctor(Row row) {
        var v = row.visits();
        return new Doctor(v.doctorId(), v.doctor(), v.department(), v.title(), v.visits(), v.completed(),
                v.visits(), v.noShows(), ratio(v.waitSeconds(), 60 * v.waitSamples()), row.net());
    }

    private static Department department(List<Row> rows) {
        var first = rows.get(0).visits();
        long total = 0, arrived = 0, absent = 0, done = 0, seconds = 0, samples = 0, net = 0, refunds = 0;
        for (var row : rows) {
            var v = row.visits();
            total += v.visits();
            arrived += v.arrived();
            absent += v.noShows();
            done += v.completed();
            samples += v.waitSamples();
            seconds += v.waitSeconds();
            net += row.net();
            refunds += row.refunded();
        }
        return new Department(first.departmentId(), first.department(), total, total, arrived, absent, done,
                net, refunds, ratio(seconds, samples * 60));
    }

    private List<Consumption> consumption(List<Drug> drugs) {
        if (drugs.isEmpty())
            return List.of();
        var products = inventory.includingArchived().stream().collect(Collectors.toMap(DrugMapper.Drug::id, d -> d));
        var through = LocalDate.now().plusDays(30);
        List<Consumption> items = new ArrayList<>();
        for (var drug : drugs) {
            var d = products.get(drug.id());
            if (d == null)
                continue;
            String alert = d.archived() ? null : d.expiredQty() > 0 ? "EXPIRED"
                    : d.available() <= d.thresholdQty() ? "LOW_STOCK"
                    : !d.expirationDate().isAfter(through) ? "EXPIRING_SOON" : null;
            items.add(new Consumption(d.id(), d.code(), d.name(), d.spec(), d.unit(), drug.dispensed(),
                    drug.returned(), drug.dispensed() - drug.returned(), drug.amountFen(), d.available(), alert));
        }
        items.sort(Comparator.comparingLong(Consumption::netAmountFen).reversed().thenComparingInt(Consumption::drugId));
        return items;
    }

    private static List<Anomaly> anomalies(List<Refund> refunds) {
        var anomalies = new ArrayList<Anomaly>();
        for (var r : refunds) {
            if (r.mismatch() == null)
                continue;
            // Local ordinal is sufficient for the display and cannot be used to retrieve a clinical or payment record.
            var id = "A" + (anomalies.size() + 1);
            anomalies.add(switch (r.mismatch()) {
                case "OVER" -> new Anomaly(id, "DUPLICATE_REFUND", "HIGH", "累计退款超出原收款", r.department(),
                        r.occurredAt(), 1, r.amount(), "同一笔挂号收款的累计退款已超过实收金额，请核对差额结算。");
                case "RETURN" -> new Anomaly(id, "POST_DISPENSE_RETURN", "MEDIUM", "退药入库数量不符",
                        r.department(), r.occurredAt(), 1, r.amount(), "处方已退药退款，入库流水合计与原处方数量不一致。");
                default -> new Anomaly(id, "OTHER", "HIGH", "退款与原收款不匹配", r.department(),
                        r.occurredAt(), 1, r.amount(), "原收款记录缺失，或其状态、项目、金额、渠道与退款不一致。");
            });
        }
        return anomalies;
    }

    private static BigDecimal delta(long current, long previous) {
        return previous <= 0 ? null : ratio(100 * (current - previous), previous);
    }

    OperationsReport on(LocalDate day) {
        var first = day.minusDays(6);
        var previous = first.minusDays(7);
        var start = first.atStartOfDay();
        var end = day.plusDays(1).atStartOfDay();
        var workloads = operations.workloads(first, day);
        var visits = mapper.visits(previous, day);
        var settlements = mapper.settlements(previous.atStartOfDay(), end);
        var cash = settlements.stream().filter(s -> !s.day().isBefore(first)).toList();
        long total = workloads.stream().mapToLong(Workload::visits).sum();
        long gross = cash.stream().mapToLong(Settlement::gross).sum();
        long refunds = cash.stream().mapToLong(Settlement::refunded).sum();
        long lastVisits = visits.stream().filter(v -> v.day().isBefore(first)).mapToLong(Visits::total).sum();
        long lastNet = settlements.stream().filter(s -> s.day().isBefore(first))
                .mapToLong(s -> s.gross() - s.refunded()).sum();
        var summary = new Summary(total, workloads.stream().mapToLong(Workload::completed).sum(), total,
                workloads.stream().mapToLong(Workload::arrived).sum(), workloads.stream().mapToLong(Workload::noShows).sum(),
                workloads.stream().mapToLong(Workload::cancelled).sum(), gross, refunds, gross - refunds,
                cash.stream().mapToLong(Settlement::transactions).sum(), delta(total, lastVisits),
                delta(gross - refunds, lastNet));
        var rows = byDoctor(workloads, mapper.revenues(start, end));
        var doctors = rows.stream().map(OperationsBoard::doctor)
                .sorted(Comparator.comparingLong(Doctor::visits).reversed().thenComparingInt(Doctor::doctorId))
                .toList();
        var departments = rows.stream().collect(Collectors.groupingBy(r -> r.visits().departmentId())).values()
                .stream().map(OperationsBoard::department)
                .sorted(Comparator.comparingLong(Department::visits).reversed().thenComparingInt(Department::departmentId))
                .toList();
        var anomalies = anomalies(mapper.refunds(start, end));
        var refundSummary = new RefundSummary(cash.stream().mapToLong(Settlement::refunds).sum(), refunds,
                anomalies.size(), anomalies.stream().mapToLong(Anomaly::amountFen).sum());
        return new OperationsReport("门诊运营分析", first, day, LocalDateTime.now().withNano(0),
                "全院近 7 日 · 金额按结算日 · 库存为当前值", summary, waits(mapper.waits(first, day)),
                trend(first, day, visits, settlements), departments, doctors, consumption(mapper.drugs(start, end)),
                refundSummary, anomalies);
    }
}

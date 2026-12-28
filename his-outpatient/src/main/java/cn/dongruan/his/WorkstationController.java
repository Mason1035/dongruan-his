package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import cn.dongruan.his.drugstore.*;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api")
public class WorkstationController {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired AppointmentService appointments;
    @org.springframework.beans.factory.annotation.Autowired ClinicalWorkflow workflow;
    @org.springframework.beans.factory.annotation.Autowired VisitDrafts drafts;
    @org.springframework.beans.factory.annotation.Autowired VisitIntake intake;
    private final Access access;
    private final HttpServletRequest request;
    private final RegisterMapper visits;
    private final PatientMapper patients;
    private final QueueMapper queue;
    private final ServiceMapper catalog;
    private final CareMapper care;
    private final MedicalRecordMapper charts;
    private final LedgerMapper ledger;
    private final DrugMapper drugs;
    private final AuditMapper audit;
    @org.springframework.beans.factory.annotation.Autowired org.springframework.jdbc.core.JdbcTemplate db;

    @org.springframework.beans.factory.annotation.Autowired NursingService nursing;
    @org.springframework.beans.factory.annotation.Autowired PatientServices patientServices;

    @org.springframework.beans.factory.annotation.Autowired Bulletins bulletins;

    private String inbox(Actor a) {
        return a.role() + "/" + a.account() + "/" + a.patientId();
    }
    public record ReadReceipt(long id) {}

    @PostMapping("/messages/read")
    @Transactional
    public RestBean<Object> read(@RequestBody ReadReceipt receipt) {
        Actor a = actor();
        String target = inbox(a);
        List<Entry> notices = messages(a);
        if (notices.stream().anyMatch(e -> e.id() == receipt.id())) {
            db.update("""
                    INSERT INTO message_read(recipient,last_event) VALUES (?,?)
                    ON DUPLICATE KEY UPDATE last_event=GREATEST(last_event,?)
                    """, target, receipt.id(), receipt.id());
        }
        return ok(true);
    }
    private List<Entry> messages(Actor a) {
        String sql = "SELECT e.* FROM audit_event e JOIN register r ON r.id=e.register_id WHERE ";
        String sort = " ORDER BY e.id DESC LIMIT 40";
        org.springframework.jdbc.core.RowMapper<Entry> mapper = (s, n)
                -> new Entry(s.getLong(1), s.getLong(2), s.getString(3), s.getString(4),
                        s.getTimestamp(5).toLocalDateTime());
        return switch (a.role()) {
            case ADMIN -> db.query(sql + "1=1" + sort, mapper);
            case MANAGER, NURSE -> List.of();
            case PATIENT -> db.query(sql + "r.patient_id=?" + sort, mapper, a.patientId());
            case DOCTOR -> db.query(sql + "r.doctor_id=?" + sort, mapper, a.doctorId());
            case REG -> db.query(sql + "1=1" + sort, mapper).stream().filter(this::billing).toList();
            default -> db.query(sql + """
                EXISTS (SELECT 1 FROM care_order o WHERE o.register_id=e.register_id AND o.kind=?
                 AND o.order_state IN ('PAID','DONE','RETURNED') AND e.activity LIKE CONCAT('%', o.item_name))
                """ + sort, mapper, a.role() == PHARMACY ? "RX" : a.role().name());
        };
    }

    public WorkstationController(Access access, HttpServletRequest request, RegisterMapper visits,
            PatientMapper patients, QueueMapper queue, ServiceMapper catalog,
            CareMapper care, MedicalRecordMapper charts, LedgerMapper ledger, DrugMapper drugs,
            AuditMapper audit) {
        this.access = access;
        this.request = request;
        this.visits = visits;
        this.patients = patients;
        this.queue = queue;
        this.catalog = catalog;
        this.care = care;
        this.charts = charts;
        this.ledger = ledger;
        this.drugs = drugs;
        this.audit = audit;
    }

    private Actor actor() {
        return access.current(request);
    }

    private RestBean<Object> ok(Object x) {
        return new RestBean<>(x);
    }

    private boolean billing(Entry e) {
        return e.activity().matches(".*(挂号|预约|报到|改约|退号|收款|缴费|退费|退款|到账).*");
    }

    // Cashiers need the item, quantity and amount, never the clinical findings.
    private List<Item> visibleOrders(Actor actor, List<Item> items) {
        workflow.attach(actor, items);
        for (Item item : items) {
            if (!RxWorkflow.refundable(item)) item.refundable = false;
        }
        if (actor.role() == REG) {
            for (Item item : items) {
                item.rxStage = null;
                item.replacesId = item.replacedById = null;
                item.resolution = null;
                item.instruction = null;
                item.document = null;
                item.report = null;
            }
        }
        return items;
    }

    @GetMapping("/screen")
    RestBean<Object> screen() {
        return ok(queue.calls(LocalDate.now()));
    }

    @GetMapping("/doctors")
    RestBean<Object> doctors(@RequestParam LocalDate day) {
        actor();
        return ok(appointments.scheduleRows(day));
    }

    public record ScheduleDay(LocalDate day, List<AppointmentService.ScheduleRow> doctors) {}

    @GetMapping("/doctors/week")
    @Transactional(readOnly = true)
    public RestBean<Object> week() {
        actor().require(REG, DOCTOR, MANAGER);
        LocalDate today = LocalDate.now();
        List<ScheduleDay> days = today.datesUntil(today.plusDays(7))
                                         .map(day -> new ScheduleDay(day, appointments.scheduleRows(day)))
                                         .toList();
        return ok(days);
    }

    @GetMapping("/board")
    @Transactional(readOnly = true)
    public RestBean<Object> board(@RequestParam(required = false) LocalDate day) {
        Actor a = actor();
        LocalDate today = LocalDate.now();
        if (day == null)
            day = today;
        Map<String, Object> board = new LinkedHashMap<>();
        board.put("actor", a);
        board.put("messages", messages(a));
        board.put("read",
                db.queryForObject("SELECT COALESCE(MAX(last_event),0) FROM message_read WHERE recipient=?",
                        Long.class, inbox(a)));
        Map<String, String> settings = new HashMap<>();
        db.query("SELECT setting_key,setting_value FROM hospital_setting",
                (org.springframework.jdbc.core.RowCallbackHandler)
                        row -> settings.put(row.getString(1), row.getString(2)));
        board.put("settings", settings);
        board.put("today", today);
        board.put("day", day);
        board.put("doctors", appointments.scheduleRows(day));
        // Closed visits still reference these IDs. Never offer them as new appointments.
        board.put("pastDoctors",db.query("""
            SELECT d.id,d.realname,d.title,p.dept_name,d.room,d.fee FROM employee d
            JOIN department p ON p.id=d.department_id
            JOIN directory_state x ON x.item_type='doctor' AND x.item_id=d.id AND x.archived=1
            WHERE EXISTS (SELECT 1 FROM register v WHERE v.doctor_id=d.id AND (? IS NULL OR v.patient_id=?))
            """,(s,n) -> new AppointmentService.ScheduleRow(
                new Doctor(s.getInt(1),s.getString(2),s.getString(3),s.getString(4),s.getString(5),
                    s.getInt(6),0,0,null,0,0),0),a.patientId(),a.patientId()));
        board.put("services", catalog.services());
        if (a.role() == NURSE) {
            board.put("nurseTodos",db.query("""
                SELECT r.id,p.real_name,r.queue_no,r.visit_state
                FROM register r JOIN patient p ON p.id=r.patient_id
                WHERE (r.visit_day=? AND r.visit_state IN ('WAITING','CALLED') AND NOT EXISTS
                   (SELECT 1 FROM nurse_observation x WHERE x.register_id=r.id))
                OR (r.visit_state='IN_VISIT' AND EXISTS
                   (SELECT 1 FROM nurse_order n WHERE n.register_id=r.id AND n.state_code='OPEN'))
                ORDER BY r.visit_day, r.queue_no
                """,(r,i)->Map.of("id",r.getLong(1),"name",r.getString(2),"queueNo",r.getInt(3),
                    "task","IN_VISIT".equals(r.getString(4))?"护理待办":"待分诊"),today));
            // The triage desk has a dedicated projection; never expose carried orders or clinical notes.
            board.put("visits", List.of());
            board.put("orders", List.of());
        } else if (a.role() == MANAGER) {
            board.put("visits", List.of());
            board.put("orders", List.of());
            board.put("trend", queue.trend(day.minusDays(27), day, null));
            board.put("revenue", ledger.revenue(day.minusDays(27).atStartOfDay(), day.plusDays(1).atStartOfDay()));
        } else if (a.role() == PATIENT) {
            board.put("profile", patients.patient(a.patientId()));
            board.put("waitlist",appointments.tickets(a));
            board.put("visits", patients.patientVisits(a.patientId()).stream().map(appointments::enrich).toList());
            board.put("orders", visibleOrders(a, care.byPatient(a.patientId())));
            board.put("calls", queue.calls(today));
        } else {
            List<Visit> all = queue.day(day);
            List<Item> orders = care.byDay(day);
            if (a.role() == DOCTOR) {
                all = all.stream().filter(v -> Objects.equals(a.doctorId(), v.doctorId)).toList();
                Set<Long> ids = new HashSet<>();
                all.forEach(v -> ids.add(v.id));
                orders = orders.stream().filter(o -> ids.contains(o.registerId)).toList();
            } else if (!a.may(REG, DOCTOR)) {
                String kind = a.role() == PHARMACY ? "RX" : a.role().name();
                orders = orders.stream().filter(o -> kind.equals(o.kind)).toList();
                Set<Long> ids = new HashSet<>();
                orders.forEach(o -> ids.add(o.registerId));
                all = all.stream().filter(v -> ids.contains(v.id)).toList();
            }
            for (Visit v : all)
                if ("BOOKED".equals(v.visitState))
                    appointments.enrich(v);
            board.put("visits", all);
            board.put("orders", visibleOrders(a, orders));
            if (day.equals(today)) {
                // Separate payloads keep daily counts, appointment lists and reporting unchanged.
                String kind = switch (a.role()) {
                    case CHECK, LAB, TREAT -> a.role().name();
                    case PHARMACY -> "RX";
                    default -> null;
                };
                Integer doctorId = a.role() == DOCTOR ? Objects.requireNonNull(a.doctorId()) : null;
                board.put("carryVisits", queue.carried(today, doctorId, kind, a.may(DOCTOR)));
                board.put("carryOrders", visibleOrders(a, care.carried(today, doctorId, kind)));
            }
            if (a.may(DOCTOR, PHARMACY))
                board.put("drugs", drugs.list());
            if (a.may(REG, DOCTOR)) {
                board.put("trend", queue.trend(day.minusDays(27), day, a.doctorId()));
                Set<Long> visible = new HashSet<>();
                all.forEach(v -> visible.add(v.id));
                board.put("events",
                        audit.activity(day.atStartOfDay(), day.plusDays(1).atStartOfDay())
                                .stream()
                                .filter(e -> a.role() == ADMIN || visible.contains(e.registerId()))
                                .filter(e -> a.role() != REG || billing(e))
                                .toList());
            }
            if (a.may(REG)) {
                board.put("revenue",
                        ledger.revenue(day.minusDays(27).atStartOfDay(), day.plusDays(1).atStartOfDay()));
            }
        }
        if (a.may(PATIENT,DOCTOR)) {
            for (var key : List.of("visits","carryVisits")) {
                if (board.get(key) instanceof List<?> rows)
                    nursing.attach(rows.stream().map(Visit.class::cast).toList());
            }
        }
        if (a.role()==DOCTOR)
            board.put("alertCount",db.queryForObject("""
                SELECT COUNT(*) FROM clinical_alert c JOIN register r ON r.id=c.register_id
                WHERE r.doctor_id=? AND c.closed_at IS NULL
                """,Integer.class,a.doctorId()));
        patientServices.attach(board,a);
        policy.brief(a,board);
        board.put("bulletins",bulletins.current(a));
        return ok(board);
    }

    @PostMapping("/visits/{id}/intake")
    public RestBean<Object> intake(@PathVariable long id, @RequestBody VisitIntake.Input input) {
        return ok(intake.submit(actor(),id,input));
    }

    @GetMapping("/visits/{id}")
    @Transactional(readOnly = true)
    public RestBean<Object> detail(@PathVariable long id) {
        Actor a = actor();
        a.require(REG, DOCTOR, PATIENT);
        Visit v = found(visits.get(id));
        a.checkVisit(v);
        appointments.enrich(v);
        Map<String, Object> m = new HashMap<>();
        m.put("visit", v);
        intake.attach(a,v,m);
        if (a.may(PATIENT,DOCTOR)) {
            nursing.attach(List.of(v));
            m.put("nursing", nursing.summary(a,v));
        }
        if (a.role()==DOCTOR && Set.of("WAITING","CALLED","IN_VISIT","FINISHED").contains(v.visitState)) {
            m.put("previous", patients.previous(v.patientId,v.id,v.visitDay,a.doctorId()));
        }
        if (a.may(DOCTOR, PATIENT)) {
            Note note = charts.note(id);
            m.put("note", note);
            m.put("amendments", ClinicalRecords.published(db,id));
            if (a.may(DOCTOR) && "IN_VISIT".equals(v.visitState))
                m.put("draft", drafts.forDetail(a, v, note));
        }
        m.put("orders", visibleOrders(a, care.items(id)));
        m.put("events", audit.events(id).stream().filter(e -> a.role() != REG || billing(e)).toList());
        m.put("receipts", a.role() == DOCTOR ? List.of() : ledger.receipts(id));
        return ok(m);
    }

    // An allowlist for the presentation screen. Never serialize a patient, chart, report or trade here.
    public record Progress(int doctorId, int queueNo, LocalDate visitDay, String visitState, String slotCode) {}
    public record Milestone(int revision, LocalDateTime confirmedAt) {}
    public record Task(String kind, String orderState, String rxStage) {}
    public record Posting(String kind, String payChannel, int amount, LocalDateTime createdAt) {}
    public record Tracker(Progress visit, Milestone note, List<Task> orders, List<Posting> receipts, long received,
            long refunded, long pending, LocalDateTime capturedAt) {}

    @GetMapping("/visits/{id}/tracking")
    @Transactional(readOnly = true)
    public RestBean<Object> tracking(@PathVariable long id) {
        actor().require(ADMIN);
        Visit visit = found(visits.get(id));
        Note chart = charts.note(id);
        List<Item> items = care.items(id);
        List<Receipt> payments = ledger.receipts(id);
        Map<Long, String> categories = new HashMap<>();
        categories.put(0L, "REG");
        for (Item item : items) categories.put(item.id, item.kind);
        List<Posting> postings = payments.stream()
                                         .map(r
                                                 -> new Posting(categories.getOrDefault(r.orderId(), "OTHER"),
                                                         r.payChannel(), r.amount(), r.createdAt()))
                                         .toList();
        long received = payments.stream().mapToLong(r -> Math.max(0, r.amount())).sum();
        long refunded = payments.stream().mapToLong(r -> Math.max(0, -(long) r.amount())).sum();
        long pending = items.stream().filter(o -> "UNPAID".equals(o.orderState)).mapToLong(Item::amount).sum();
        return ok(new Tracker(
                new Progress(visit.doctorId, visit.queueNo, visit.visitDay, visit.visitState, visit.slotCode),
                chart == null ? null : new Milestone(chart.revision(), chart.confirmedAt()),
                items.stream().map(o -> new Task(o.kind, o.orderState, o.rxStage)).toList(), postings, received, refunded,
                pending, LocalDateTime.now()));
    }

    @GetMapping("/visits/{id}/history")
    RestBean<Object> history(@PathVariable long id) {
        Actor a = actor();
        a.require(DOCTOR);
        Visit visit = found(visits.get(id));
        a.checkVisit(visit);
        return ok(patients.previous(visit.patientId, visit.id, visit.visitDay, a.doctorId()));
    }

    @GetMapping("/receipts")
    RestBean<Object> receipts(@RequestParam LocalDate day) {
        actor().require(REG);
        return ok(ledger.ledger(day.atStartOfDay(), day.plusDays(1).atStartOfDay()));
    }
}

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.common.*;
import java.time.*;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Bootstrap implements ApplicationRunner {
    private final JdbcTemplate db;
    private final boolean sample;
    @org.springframework.beans.factory.annotation.Autowired IdentityDirectory identities;
    @org.springframework.beans.factory.annotation.Autowired Access access;

    public Bootstrap(JdbcTemplate db, @Value("${his.sample}") boolean sample) {
        this.db = db;
        this.sample = sample;
    }

    static final String[] DEPARTMENTS = {"呼吸内科", "消化内科", "心血管内科", "普外科", "儿科", "眼科"};
    static final String[] DOCTORS = {
            "陈嘉宁", "林敬文", "唐若南", "许明哲", "沈清禾", "周叙", "徐亦安", "叶舒"};
    static final int[] DEPT = {1, 2, 3, 4, 5, 6, 1, 2};
    static final int[] FEES = {2500, 1800, 3500, 1800, 2500, 1800, 1800, 2500};
    static final String[] ROOMS = {
            "3F · 301", "3F · 302", "3F · 303", "4F · 401", "4F · 402", "4F · 403", "3F · 305", "3F · 306"};
    static final String[] ITEMS = {"胸部影像检查", "心电图检查", "腹部超声", "视力检查", "血常规", "尿常规",
            "生化检验", "免疫检验", "门诊换药", "雾化处置", "清创处置", "护理处置"};
    static final int[] PRICES = {12800, 4500, 9600, 1800, 2400, 1500, 8600, 7200, 3500, 2800, 6000, 2000};
    static final String[] KINDS = {"CHECK", "LAB", "TREAT"};
    static final String[] DESKS = {"2F · 检查区", "2F · 检验区", "2F · 处置区"};
    @org.springframework.beans.factory.annotation.Autowired TrainingCatalog catalog;
    static final String[] NAMES = {"周沐阳", "陆思雨", "许安然", "陈星野", "罗云舒", "江晨", "徐文博",
            "钱语桐", "李思远", "梁书言", "林可心", "吴浩然", "张明轩", "王建国", "孙晓敏", "陈嘉怡",
            "刘文清", "徐诗涵", "赵宇航", "苏若琳", "沈凯", "周子涵", "张雅琴", "郑安宁", "杨明", "李梦瑶",
            "周瑾瑜", "秦可", "顾子轩", "唐静", "何云", "王欣怡", "付小满", "杜雨", "黄静怡", "谢知遥"};

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Only the login survives on MySQL. Payment capabilities stay in memory, so cancel unsettled links.
        db.update("""
                UPDATE expense_records SET pay_state='CANCELLED', active_order=NULL, created_at=CURRENT_TIMESTAMP,
                       reason='服务重启，未收款'
                WHERE pay_state='PENDING'
                """);
        if (db.queryForObject("SELECT COUNT(*) FROM work_lock", Integer.class) > 0) {
            identities.initialize(access.demo, sample);
            return;
        }
        db.update("INSERT INTO work_lock VALUES(1,1)");
        for (int i = 0; i < DEPARTMENTS.length; i++)
            db.update("INSERT INTO department(id,dept_code,dept_name,dept_type) VALUES(?,?,?,'门诊')", i + 1,
                    "D0" + (i + 1), DEPARTMENTS[i]);
        for (int i = 0; i < DOCTORS.length; i++)
            db.update("INSERT INTO employee VALUES(?,?,?,?,?,?)", i + 1, DOCTORS[i], DEPT[i],
                    FEES[i] > 2000 ? "主任医师" : "主治医师", ROOMS[i], FEES[i]);
        for (int i = 0; i < ITEMS.length; i++)
            db.update("INSERT INTO medical_technology VALUES(?,?,?,?,?)", i + 1, ITEMS[i], KINDS[i / 4],
                    PRICES[i], DESKS[i / 4]);
        var medicines = catalog.populate(sample);
        if (sample)
            seed(medicines);
        identities.initialize(access.demo, sample);
    }

    // All people, products and transactions are fictional. The aggregate views use the
    // same ledger and register rows as the workstations. No fixed chart totals.
    private void seed(List<TrainingCatalog.Product> medicines) {
        LocalDate today = LocalDate.now();
        LocalDateTime clock = LocalDateTime.now().withNano(0);
        // Populate demonstration shifts only on first initialization. No artificial reservations.
        int[][] shifts = {
            {28, 20, 32, 24, 24, 16,  4,  0},
            {30, 28,  5, 18, 20,  0, 24, 28},
            { 0, 16, 26, 32,  4, 24, 30, 16},
            {22, 24,  0, 22, 16, 32, 24,  3},
            { 5, 30, 26, 16, 22, 24,  0, 24},
            {24, 20, 12, 28,  0,  5, 24, 30}
        };
        List<Object[]> slots = new ArrayList<>();
        for (int i = 0; i < shifts.length; ++i)
            for (int j = 0; j < shifts[i].length; ++j)
                slots.add(new Object[] {j + 1, today.plusDays(i + 1), shifts[i][j]});
        db.batchUpdate("INSERT INTO scheduling(doctor_id,visit_day,quota) VALUES (?,?,?)", slots);
        String[] families = {"杜", "程", "薛", "易", "贾", "谢", "宋", "韩", "许", "潘", "卢", "梁", "赵",
                "白", "谭", "余"};
        String[] firstNames = {"云帆", "嘉禾", "文瑾", "向阳", "逸林", "可欣", "雨桐", "子涵", "星宇"};
        String disabled = RegistrationService.PASSWORDS.encode(UUID.randomUUID().toString());
        List<Object[]> people = new ArrayList<>(), visits = new ArrayList<>(), charges = new ArrayList<>(),
                       notes = new ArrayList<>(), orders = new ArrayList<>(), events = new ArrayList<>();
        for (int i = 0; i < 140; i++) {
            int j = i % NAMES.length;
            people.add(new Object[] {i + 1,
                    i < NAMES.length ? NAMES[j]
                                     : families[i % families.length] + firstNames[i / families.length],
                    j % 3 == 0 ? "男" : "女", j % 8 == 4 ? 7 : 19 + (i * 13 + 6) % 52, disabled,
                    clock.minusDays(30)});
        }
        int[] daily = {53, 79, 68, 81, 64, 56, 68, 82, 101, 87, 70, 84, 78, 90, 64, 87, 71, 98, 79, 91, 82,
                77, 104, 89, 118, 97, 112, 126};
        int visitId = 0, orderId = 0;
        for (int k = 0; k < daily.length; k++) {
            LocalDate day = today.minusDays(daily.length - 1 - k);
            boolean current = day.equals(today);
            int count = daily[k];
            LocalDateTime end = current ? clock : day.atTime(17, 30);
            for (int i = 0; i < count; i++) {
                visitId++;
                int back = count - 1 - i;
                int doc = (i * 5 + k) % 8;
                if (current && back == 11)
                    doc = 6;
                if (current && back == 12)
                    doc = 4;
                if (current && back == 13)
                    doc = 2;
                int pid = current ? (back == 14 ? 1 : back == 0 ? 15 : back + 1) : ((i + k * 27) % 140 + 1);
                LocalDateTime at = end.minusSeconds((long) back
                                * Math.max(1,
                                        Math.min(175,
                                                Math.max(1, end.toLocalTime().toSecondOfDay() - 7 * 3600)
                                                        / count))
                        + 35);
                if (at.toLocalDate().isBefore(day))
                    at = day.atStartOfDay();
                String state = !current || back >= 30 ? "FINISHED"
                        : back < 11                   ? "WAITING"
                        : back < 14                   ? "CALLED"
                                                      : "IN_VISIT";
                // Vary historical attendance and waits across sessions, keeping the
                // same fixed patient/doctor set and today's active teaching cases.
                if (!current) {
                    int minute = (i * 412 / count);
                    at = day.atTime(8, 0).plusMinutes(minute + (minute >= 206 ? 112 : 0));
                    if ((i * 3 + k) % 29 == 0) state = "NO_SHOW";
                    else if ((i + k * 7) % 37 == 0) state = "CANCELLED";
                }
                boolean seen = state.equals("FINISHED") || state.equals("IN_VISIT");
                boolean done = state.equals("FINISHED");
                LocalDateTime update = at.plusSeconds(
                        Math.min(Math.max(0, Duration.between(at, end).toSeconds()), seen ? 120 : 0));
                if (current && !done && back >= 11) {
                    update = clock.minusSeconds(25L * (back - 10));
                    if (update.isBefore(at))
                        update = at;
                }
                if (!current)
                    update = state.equals("NO_SHOW") ? end
                            : at.plusMinutes(done ? 14 + (i * 11 + doc * 7 + k) % 31 : 4);
                long elapsed = Math.max(0, Duration.between(at, update).toSeconds());
                long wait = 60L * (3 + (i * 13 + k + doc * 5) % 33);
                LocalDateTime start = seen ? at.plusSeconds(Math.min(wait, elapsed * 4 / 5)) : null;
                visits.add(new Object[] {visitId, pid, doc + 1, day, i + 1, state, at,
                        state.equals("CALLED") ? update : null, start, done ? update : null, update});
                charges.add(new Object[] {visitId, 0, FEES[doc], "挂号收款", "许晴", at});
                {
                    events.add(
                            new Object[] {visitId, "许晴", "挂号成功 · " + DEPARTMENTS[DEPT[doc] - 1], at});
                    if (state.equals("CANCELLED")) {
                        charges.add(new Object[] {visitId, 0, -FEES[doc], "退号退款", "许晴", update});
                        events.add(new Object[] {visitId, "许晴", "退号退款", update});
                    } else if (state.equals("NO_SHOW"))
                        events.add(new Object[] {visitId, "系统", "预约未报到 · 退费请联系窗口", update});
                    else if (seen || "CALLED".equals(state))
                        events.add(new Object[] {visitId, DOCTORS[doc], seen ? "开始接诊" : "诊室叫号",
                                seen ? start : update});
                }
                if (!seen)
                    continue;
                boolean rx = !done && (back == 14 || back == 18 || back == 22 || back >= 26);
                notes.add(new Object[] {visitId, "门诊复诊，查看近期报告", "情况记录待补充",
                        "已询问，详见接诊记录", done || rx ? "常规随访（模拟）" : "", "", 1, update,
                        done || rx ? update : null});
                int idx = rx ? back % medicines.size() : (i % 12);
                String kind = rx ? "RX" : KINDS[idx / 4];
                if (!done && !rx) {
                    idx = (back % 3) * 4 + (back % 4);
                    kind = KINDS[idx / 4];
                }
                String status = done || back >= 28 ? "DONE" : back >= 23 ? "UNPAID" : "PAID";
                int price = rx ? medicines.get(idx).priceFen() : PRICES[idx];
                String name = rx ? medicines.get(idx).name() + " · " + medicines.get(idx).spec() : ITEMS[idx];
                orders.add(new Object[] {++orderId, visitId, kind, idx + 1, name, 1, price, "演示项目",
                        status, !rx && status.equals("DONE") ? (kind.equals("CHECK") ? "检查" : kind.equals("LAB") ? "检验" : "处置") + "记录已归档（演示数据）" : null, update,
                        update});
                if (!status.equals("UNPAID"))
                    charges.add(new Object[] {visitId, orderId, price, "窗口收款", "许晴", update});
                events.add(new Object[] {visitId, DOCTORS[doc], "开立 · " + name, update});
                if (done)
                    events.add(new Object[] {visitId, DOCTORS[doc], "就诊完成", update});
            }
        }
        db.batchUpdate("INSERT INTO patient VALUES(?,?,?,?,?,?)", people);
        db.batchUpdate("INSERT INTO register VALUES(?,?,?,?,?,?,?,?,?,?,?)", visits);
        db.batchUpdate("INSERT INTO medical_record VALUES(?,?,?,?,?,?,?,?,?)", notes);
        db.batchUpdate("INSERT INTO care_order VALUES(?,?,?,?,?,?,?,?,?,?,?,?)", orders);
        catalog.seedDocuments();
        db.batchUpdate(
                "INSERT INTO expense_records(register_id,order_id,amount,method,actor,created_at) VALUES(?,?,?,?,?,?)",
                charges);
        events.sort(Comparator.comparing((Object[] row) -> (LocalDateTime) row[3])
                        .thenComparingInt(row -> (Integer) row[0]));
        db.batchUpdate(
                "INSERT INTO audit_event(register_id,actor,activity,created_at) VALUES(?,?,?,?)", events);
        // Fixture statements are intentionally separate from the clinician's chart.
        org.springframework.jdbc.datasource.init.ResourceDatabasePopulator seedIntake =
                new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                        new org.springframework.core.io.ClassPathResource("sample-intake.sql"));
        seedIntake.setSqlScriptEncoding("UTF-8");
        seedIntake.execute(java.util.Objects.requireNonNull(db.getDataSource()));
    }
}

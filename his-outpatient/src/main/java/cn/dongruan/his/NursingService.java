package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Nursing records never replace the doctor's chart. One ticket can have multiple return cycles. */
@Service
public class NursingService {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    private final JdbcTemplate db;
    private final RegisterMapper visits;
    private final AuditMapper audit;
    private final SubmissionMapper gate;
    private final AppointmentService appointments;

    NursingService(JdbcTemplate db, RegisterMapper visits, AuditMapper audit, SubmissionMapper gate,
                   AppointmentService appointments) {
        this.db=db;
        this.visits=visits;
        this.audit=audit;
        this.gate=gate;
        this.appointments=appointments;
    }
    public record Command(String action,long patientId,int doctorId,int revision,Long taskId,
            BigDecimal temperature,Integer systolic,Integer diastolic,Integer pulse,Integer oxygen,
            String concern,String text) {}
    public record Observation(int revision, BigDecimal temperature, Integer systolic, Integer diastolic,
            Integer pulse,Integer oxygen,String destination,String concern,String author,
            LocalDateTime recordedAt,String acknowledgedBy,LocalDateTime acknowledgedAt) {}
    public record Work(long id,String content,String state,String creator,LocalDateTime createdAt,
                       String executor,LocalDateTime completedAt,String outcome,int revision) {}
    public record Summary(List<Observation> observations,List<Work> tasks) {}
    public record DeskLine(long id, long patientId, String name, String gender, int age, int queueNo,
            int doctorId, LocalDate day,String state,int skippedCount,int queueRank,ReturnLine returnLine,
            boolean canReturn, Observation observation,List<Work> tasks) {}
    private record ReturnRow(long visit,LocalDate day,long cycle,int version,String state,int number,
                             int rank,LocalDateTime calledAt,int doctorId) {}
    private static ReturnRow row(ResultSet r) throws SQLException {
        return new ReturnRow(r.getLong("register_id"),r.getDate("service_day").toLocalDate(),
                r.getLong("cycle_id"),r.getInt("revision"),r.getString("queue_state"),r.getInt("display_no"),
                r.getInt("rank_no"),r.getObject("called_at",LocalDateTime.class),r.getInt("doctor_id"));
    }
    private static String ids(List<Visit> list) {
        return list.stream().map(v->Long.toString(v.id)).collect(Collectors.joining(","));
    }
    void attach(List<Visit> list) {
        var active=list.stream().filter(v->"IN_VISIT".equals(v.visitState)).toList();
        if(active.isEmpty())return;
        // Only trusted numeric IDs from prior, scoped DB queries reach the IN clause.
        Map<Long,Visit> allowed=new HashMap<>();
        active.forEach(v->{v.canReturn=false; allowed.put(v.id,v);});
        Map<Long,Long> cycles=new HashMap<>();
        db.query(READY+" AND r.id IN ("+ids(active)+") GROUP BY r.id",
                (RowCallbackHandler)r->{ cycles.put(r.getLong(1),r.getLong(2)); allowed.get(r.getLong(1)).canReturn=true; });
        db.query("""
            SELECT q.*,(SELECT COUNT(*) FROM return_queue p WHERE p.doctor_id=q.doctor_id
                AND p.service_day=q.service_day AND p.queue_state IN ('WAITING','CALLED')
                AND (p.rank_no<q.rank_no OR p.queue_state='CALLED') AND p.register_id<>q.register_id) AS ahead
            FROM return_queue q WHERE q.service_day=? AND q.register_id IN (
            """+ids(active)+")",(RowCallbackHandler)r->{
                ReturnRow q=row(r);
                var v=allowed.get(q.visit());
                if(v!=null && v.doctorId==q.doctorId() && Objects.equals(cycles.get(v.id),q.cycle())) {
                    v.returnLine=new ReturnLine(q.state(),q.number(),q.version(),r.getInt("ahead")+1,q.calledAt());
                    v.canReturn=false;
                }
            },LocalDate.now());
    }
    private Map<Long,List<Observation>> observations(List<Visit> list) {
        Map<Long,List<Observation>> result=new HashMap<>();
        if(!list.isEmpty())db.query("SELECT * FROM nurse_observation WHERE register_id IN ("+ids(list)+") ORDER BY revision DESC",
            (RowCallbackHandler)r->result.computeIfAbsent(r.getLong("register_id"),k->new ArrayList<>()).add(
                new Observation(r.getInt("revision"),r.getBigDecimal("temperature"),r.getObject("systolic",Integer.class),
                r.getObject("diastolic",Integer.class),r.getObject("pulse",Integer.class),r.getObject("oxygen",Integer.class),
                r.getString("destination"),r.getString("concern"),r.getString("author"),
                r.getObject("recorded_at",LocalDateTime.class),r.getString("acknowledged_by"),
                r.getObject("acknowledged_at",LocalDateTime.class))));
        return result;
    }
    private Map<Long,List<Work>> tasks(List<Visit> list) {
        Map<Long,List<Work>> result=new HashMap<>();
        if(!list.isEmpty())db.query("SELECT * FROM nurse_order WHERE register_id IN ("+ids(list)+") ORDER BY id DESC",
            (RowCallbackHandler)r->result.computeIfAbsent(r.getLong("register_id"),k->new ArrayList<>()).add(
                new Work(r.getLong("id"),r.getString("content"),r.getString("state_code"),r.getString("creator"),
                  r.getObject("created_at",LocalDateTime.class),r.getString("executor"),
                  r.getObject("completed_at",LocalDateTime.class),r.getString("outcome"),r.getInt("revision"))));
        return result;
    }
    Summary summary(Actor a,Visit v) {
        a.require(DOCTOR,PATIENT);
        a.checkVisit(v);
        var obs=observations(List.of(v)).getOrDefault(v.id,List.of());
        if(a.role()==PATIENT) {
            // Patient can read measurements, not internal handover notes or assignment information.
            return new Summary(obs.stream().map(o->new Observation(o.revision,o.temperature,o.systolic,o.diastolic,
                o.pulse,o.oxygen,o.destination,"","",o.recordedAt,null,null)).toList(),List.of());
        }
        return new Summary(obs,tasks(List.of(v)).getOrDefault(v.id,List.of()));
    }
    private static final String READY="""
        SELECT r.id,MAX(o.id) AS cycle FROM register r JOIN care_order o ON r.id=o.register_id
        LEFT JOIN medical_record n ON n.register_id=r.id
        WHERE r.visit_state='IN_VISIT' AND o.kind<>'RX' AND o.order_state='DONE' AND n.confirmed_at IS NULL
        AND NOT EXISTS (SELECT 1 FROM care_order p WHERE p.register_id=r.id AND
             ((p.kind<>'RX' AND p.order_state IN ('UNPAID','PAID'))
             OR (p.kind='RX' AND p.order_state IN ('UNPAID','PAID','DONE'))))
        """;
    @Transactional(readOnly=true)
    public List<DeskLine> desk(Actor actor) {
        actor.require(NURSE);
        var list=db.query("""
            SELECT r.id,r.patient_id,p.real_name,p.gender,p.age,r.queue_no,r.doctor_id,r.visit_day,r.visit_state,
              COALESCE(b.skipped_count,0),COALESCE(b.queue_rank,r.queue_no)
            FROM register r JOIN patient p ON r.patient_id=p.id LEFT JOIN visit_booking b ON b.register_id=r.id
            WHERE (r.visit_day=? AND r.visit_state IN ('WAITING','CALLED')) OR
              (r.visit_state='IN_VISIT' AND (r.visit_day=? OR EXISTS(SELECT 1 FROM nurse_order t WHERE t.register_id=r.id AND t.state_code='OPEN')
                OR EXISTS(SELECT 1 FROM return_queue h WHERE h.register_id=r.id AND h.service_day=?)))
            ORDER BY r.visit_day DESC,COALESCE(b.queue_rank,r.queue_no)
            """,(r,i)->{
                Visit v=new Visit();v.id=r.getLong(1);v.patientId=r.getLong(2);v.realName=r.getString(3);v.gender=r.getString(4);
                v.age=r.getInt(5);v.queueNo=r.getInt(6);v.doctorId=r.getInt(7);v.visitDay=r.getDate(8).toLocalDate();
                v.visitState=r.getString(9);v.skippedCount=r.getInt(10);v.queueRank=r.getInt(11);return v;
            },LocalDate.now(),LocalDate.now(),LocalDate.now());
        attach(list);
        var obs=observations(list);
        var allTasks=tasks(list);
        return list.stream().map(v->new DeskLine(v.id,v.patientId,v.realName,v.gender,v.age,v.queueNo,
            v.doctorId,v.visitDay,v.visitState,v.skippedCount,v.queueRank,v.returnLine,
            Boolean.TRUE.equals(v.canReturn),obs.getOrDefault(v.id,List.of()).stream().findFirst().orElse(null),
            allTasks.getOrDefault(v.id,List.of()))).toList();
    }

    void ensureRoomFree(int doctorId,long id) {
        check(db.queryForObject("""
          SELECT COUNT(*) FROM return_queue WHERE doctor_id=? AND service_day=? AND queue_state='CALLED'
          AND register_id<>?
          """,Integer.class,doctorId,LocalDate.now(),id)==0,"本诊室正在呼叫回诊患者，请先接诊或过号");
    }

    void closeReturn(Visit v, Actor a) {
        if(db.update("""
            UPDATE return_queue SET queue_state='SEEN',revision=revision+1,handled_at=CURRENT_TIMESTAMP
            WHERE register_id=? AND queue_state IN ('WAITING','CALLED')
            """,v.id)>0) {
            record(v,a,"医生继续接诊");
            appointments.queueChanged();
        }
    }
    void beforeFinish(Visit v) {
        check(db.queryForObject("SELECT COUNT(*) FROM nurse_order WHERE register_id=? AND state_code='OPEN'",Integer.class,v.id)==0,
                "尚有未执行的护理任务，请先核对");
        check(db.queryForObject("SELECT COUNT(*) FROM nurse_observation WHERE register_id=? AND concern<>'' AND acknowledged_at IS NULL",Integer.class,v.id)==0,
                "分诊护士有情况上报，请先确认已阅");
    }
    private void record(Visit v,Actor actor,String action) {
        audit.event(v.id,actor.signature(),action,LocalDateTime.now());
    }
    private static void bounded(Integer v,int max) {
        if (v!=null && (v<0 || v>max)) throw new Fault(400,"请核对录入的数值和单位");
    }
    private void observe(Visit v, Actor a, Command in) {
        bounded(in.systolic,999); bounded(in.diastolic,999); bounded(in.pulse,999); bounded(in.oxygen,100);
        check((in.systolic==null)==(in.diastolic==null),"血压需同时填写收缩压和舒张压");
        if(in.temperature!=null)
            check(in.temperature.scale()<=1 && in.temperature.signum()>0 && in.temperature.compareTo(BigDecimal.valueOf(100))<0,
                    "体温以摄氏度录入，最多一位小数");
        var concern=clean(in.concern,240,"上报内容");
        var current=observations(List.of(v)).getOrDefault(v.id,List.of()).stream().findFirst().orElse(null);
        check(in.revision==(current==null?0:current.revision),"分诊记录已更新，请刷新后复核");
        String room=db.queryForObject("SELECT room FROM employee WHERE id=?",String.class,v.doctorId);
        String actual=required(room,80,"诊室");
        check(actual.equals(in.text),"诊室已调整，请重新核对目的地");
        db.update("""
            INSERT INTO nurse_observation(register_id,revision,doctor_id,temperature,systolic,diastolic,pulse,oxygen,
              destination,concern,author,recorded_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)
            """,v.id,in.revision+1,v.doctorId,in.temperature,in.systolic,in.diastolic,in.pulse,in.oxygen,
                 actual,concern,a.signature());
        record(v,a,concern.isEmpty()?"护士已核对分诊信息":"护士上报情况 · 待医生核对");
    }
    private void returnAction(Visit v,Actor a,Command in) {
        check("IN_VISIT".equals(v.visitState),"仅接诊中的原就诊可回诊");
        var today=LocalDate.now();
        Long cycle=db.query(READY+" AND r.id=? GROUP BY r.id",(rs,i)->rs.getLong("cycle"),v.id).stream().findFirst().orElse(null);
        check(cycle!=null,"本次尚未满足回诊条件，或医生已确认诊断");
        var old=db.query("SELECT * FROM return_queue WHERE register_id=? FOR UPDATE",(rs,i)->row(rs),v.id)
                .stream().findFirst().orElse(null);
        int rank=db.queryForObject("SELECT COALESCE(MAX(rank_no),0)+1 FROM return_queue WHERE service_day=?",Integer.class,today);
        if ("join".equals(in.action)) {
            check(in.revision==0 && (old==null || !today.equals(old.day) || (old.state.equals("SEEN") && old.cycle!=cycle)),
                   "本次回诊已报到或已接诊，请刷新");
            int no=v.visitDay.equals(today)?v.queueNo:db.queryForObject(
                    "SELECT COALESCE(MAX(display_no),80000)+1 FROM return_queue WHERE service_day=? AND display_no>80000",
                    Integer.class,today);
            check(no<=999999,"回诊号码已用尽，请联系分诊台");
            if(old==null)db.update("""
                    INSERT INTO return_queue(register_id,service_day,doctor_id,display_no,cycle_id,revision,queue_state,rank_no,joined_at)
                       VALUES(?,?,?,?,?,1,'WAITING',?,CURRENT_TIMESTAMP)
                    """,v.id,today,v.doctorId,no,cycle,rank);
            else db.update("""
                    UPDATE return_queue SET service_day=?,doctor_id=?,display_no=?,cycle_id=?,revision=revision+1,
                    queue_state='WAITING',rank_no=?,joined_at=CURRENT_TIMESTAMP,called_at=NULL,handled_at=NULL WHERE register_id=?
                    """,today,v.doctorId,no,cycle,rank,v.id);
            record(v,a,"已回诊报到 · 沿用原就诊");
        } else {
            check(old!=null && today.equals(old.day) && old.version==in.revision && old.cycle==cycle
                    && !old.state.equals("SEEN"),"队列已更新，请刷新后核对");
            if("call".equals(in.action)) {
                ensureRoomFree(v.doctorId,v.id);
                check(visits.calling(v.doctorId,today,v.id)==0,"本诊室正在呼叫初诊患者，请先完成接诊或过号");
                db.update("UPDATE return_queue SET queue_state='CALLED',revision=revision+1,called_at=CURRENT_TIMESTAMP WHERE register_id=?",v.id);
                record(v,a,"回诊叫号");
            } else if("skip".equals(in.action)){
                check(old.state.equals("CALLED"),"仅已呼叫的回诊患者可以过号");
                db.update("UPDATE return_queue SET queue_state='WAITING',revision=revision+1,called_at=NULL,rank_no=? WHERE register_id=?",rank,v.id);
                record(v,a,"回诊过号 · 已重排");
            } else {
                check("resume".equals(in.action),"未知操作");
                closeReturn(v,a);
                return;
            }
        }
        appointments.queueChanged();
    }

    @Transactional
    public void submit(Actor a,long id,Command in) {
        String action=required(in.action(),24,"护理操作");
        check(action.equals(in.action()),"请核对护理操作");
        switch(action) {
            case "join" -> a.require(PATIENT,NURSE);
            case "observe","complete","requeue" -> a.require(NURSE);
            case "call","resume","order","cancel","ack" -> a.require(DOCTOR);
            case "skip" -> a.require(NURSE,DOCTOR);
            default -> throw new Fault(400,"未知护理操作");
        }
        if(a.role()==NURSE && "skip".equals(action))policy.guard(a,"TRIAGE_SKIP");
        gate.gate();
        Visit v=found(visits.lock(id));
        a.checkVisit(v);
        check(v.patientId==in.patientId && v.doctorId==in.doctorId,"就诊对象已变化，请刷新");
        boolean active="IN_VISIT".equals(v.visitState);
        boolean arrived=v.visitDay.equals(LocalDate.now()) && Set.of("WAITING","CALLED").contains(v.visitState);
        check(active || arrived,"该就诊当前不可办理");
        if(a.role()==NURSE && !v.visitDay.equals(LocalDate.now()))
            check(db.queryForObject("""
                SELECT COUNT(*) FROM register r WHERE r.id=? AND (EXISTS(SELECT 1 FROM nurse_order n
                WHERE n.register_id=r.id AND n.state_code='OPEN') OR EXISTS(SELECT 1 FROM return_queue q
                WHERE q.register_id=r.id AND q.service_day=?))
                """,Integer.class,id,LocalDate.now())>0,"请核对当日分诊列表");
        switch(action) {
            case "observe" -> observe(v,a,in);
            case "requeue" -> {
                policy.guard(a,"TRIAGE_SKIP");
                check(arrived && "CALLED".equals(v.visitState) && v.skippedCount==in.revision,"请刷新并核对叫号状态");
                v.visitState="WAITING";
                v.calledAt=null;
                v.updatedAt=LocalDateTime.now();
                appointments.requeue(v);
                visits.save(v);
                record(v,a,"护士核对过号 · 已重排");
                appointments.queueChanged();
            }
            case "ack" -> {
                check(db.update("""
                    UPDATE nurse_observation SET acknowledged_by=?,acknowledged_at=CURRENT_TIMESTAMP
                    WHERE register_id=? AND revision=? AND concern<>'' AND acknowledged_at IS NULL
                    """,a.signature(),id,in.revision)==1,"上报已处理或记录不存在");
                record(v,a,"已阅护士上报");
            }
            case "order" -> {
                check(active,"接诊后才能下达护理任务");
                String text=required(in.text,260,"护理任务");
                check(db.queryForObject("SELECT COUNT(*) FROM nurse_order WHERE register_id=? AND state_code='OPEN' AND content=?",
                    Integer.class,id,text)==0,"已有相同护理待办");
                db.update("""
                    INSERT INTO nurse_order(register_id,content,state_code,creator,created_at,revision)
                    VALUES(?,?,'OPEN',?,CURRENT_TIMESTAMP,1)
                    """,id,text,a.signature());
                record(v,a,"新增护理任务");
            }
            case "cancel","complete" -> {
                check(active,"护理任务已失效");
                boolean done=action.equals("complete");
                check(db.update("""
                    UPDATE nurse_order SET state_code=?,executor=?,completed_at=CURRENT_TIMESTAMP,outcome=?,revision=revision+1
                    WHERE register_id=? AND id=? AND state_code='OPEN' AND revision=?
                    """,done?"DONE":"CANCELLED",a.signature(),required(in.text,260,done?"执行情况":"撤销原因"),
                    id,in.taskId,in.revision)==1,"任务已处理或不属于本次就诊");
                record(v,a,done?"护理任务已执行":"护理任务已撤销");
            }
            default -> returnAction(v,a,in);
        }
    }
}

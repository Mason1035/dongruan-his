package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PatientServices {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    private final JdbcTemplate db;
    private final AuditMapper audit;
    private final RegisterMapper visits;
    private final ScheduleMapper schedules;
    PatientServices(JdbcTemplate db, AuditMapper audit, RegisterMapper visits,ScheduleMapper schedules){
        this.db=db; this.audit=audit; this.visits=visits; this.schedules=schedules;
    }
    public record Choice(long patientId,int doctorId,Boolean selected,int revision) {}
    public record Bio(int doctorId,String description,int revision) {}
    public record Rating(long patientId,int score,String topic) {}
    public record Statistics(String department,String doctor,String topic,int score,long count) {}
    static final Set<String> TOPICS=Set.of("预约挂号","候诊秩序","医患沟通","检查检验","取药服务","缴费退费","整体体验");

    void attach(Map<String,Object> board,Actor actor){
        if(actor.may(PATIENT,MANAGER,REG))board.put("bios",db.query("""
             SELECT doctor_id,description,revision FROM doctor_profile ORDER BY doctor_id
             """,(r,i)->new Bio(r.getInt(1),r.getString(2),r.getInt(3))));
        if(actor.role()!=PATIENT)return;
        board.put("preferences",db.query("""
             SELECT patient_id,doctor_id,selected,revision FROM preferred_doctor WHERE patient_id=? ORDER BY updated_at DESC
             """,(r,i)->new Choice(r.getLong(1),r.getInt(2),r.getBoolean(3),r.getInt(4)),actor.patientId()));
        board.put("ratedVisits",db.queryForList(
            "SELECT register_id FROM visit_feedback WHERE patient_id=?",Long.class,actor.patientId()));
        if(board.get("visits") instanceof List<?> all)for(Object row:all) {
            if(row instanceof Visit v && "WAITING".equals(v.visitState) && v.ahead!=null && v.ahead>0
                    && LocalDate.now().equals(v.visitDay)) estimate(v);
        }
    }
    // Use observed intervals between starts in this room only. Exclude session breaks and sparse samples.
    private void estimate(Visit v) {
        List<LocalDateTime> stamps=db.query("""
            SELECT started_at FROM register WHERE doctor_id=? AND visit_day=? AND started_at<=?
                 AND started_at>=? ORDER BY started_at DESC LIMIT 12
            """,(r,i)->r.getObject(1,LocalDateTime.class),v.doctorId,v.visitDay,
                LocalDateTime.now(),LocalDateTime.now().minusHours(3));
        List<Long> gaps=new ArrayList<>();
        for(int i=1;i<stamps.size();i++) {
            long seconds=Duration.between(stamps.get(i),stamps.get(i-1)).getSeconds();
            if(seconds>=60 && seconds<=1800)gaps.add(seconds);
        }
        if(gaps.size()<4 || stamps.get(0).isBefore(LocalDateTime.now().minusMinutes(30)))return;
        Collections.sort(gaps);
        v.estimatedMinutes=Math.toIntExact(Math.round((v.ahead*1.0)*gaps.get(gaps.size()/2)/60.0));
        v.sampleIntervals=gaps.size();
    }
    private static void own(Actor a,long patient){
        if(a.role()!=PATIENT||!Objects.equals(a.patientId(),patient))throw new Fault(403,"请核对当前就诊卡");
    }
    private void realDoctor(int id){
        check(schedules.doctors(LocalDate.now()).stream().anyMatch(d->d.id()==id),"暂时无法选择该医生，请刷新");
    }
    @Transactional public void choose(Actor a,Choice p) {
        own(a,p.patientId());
        check(p.selected()!=null&&p.revision()>=0&&p.revision()<Integer.MAX_VALUE,"请重新选择");
        if(p.selected())realDoctor(p.doctorId());
        LocalDateTime now=LocalDateTime.now();
        if(p.revision()==0){
            check(p.selected(),"请重新加载常用医生");
            db.update("INSERT INTO preferred_doctor(patient_id,doctor_id,selected,revision,updated_at) VALUES(?,?,1,1,?)",
                p.patientId(),p.doctorId(),now);
        }else check(db.update("""
            UPDATE preferred_doctor SET selected=?,revision=revision+1,updated_at=?
            WHERE patient_id=? AND doctor_id=? AND revision=?
            """,p.selected()?1:0,now,p.patientId(),p.doctorId(),p.revision())==1,"常用医生已变化，请刷新后核对");
    }
    @Transactional public void profile(Actor a,Bio bio) {
        a.require(MANAGER);
        policy.guard(a,"PROFILE");
        realDoctor(bio.doctorId());
        check(bio.revision()>=0 && bio.revision()<Integer.MAX_VALUE,"请核对版本");
        String intro=clean(bio.description(),300,"出诊介绍");
        LocalDateTime now=LocalDateTime.now();
        if(bio.revision()==0) {
            check(!intro.isEmpty(),"请填写出诊介绍");
            db.update("INSERT INTO doctor_profile(doctor_id,description,revision,updated_at) VALUES(?,?,1,?)",
                    bio.doctorId(),intro,now);
        }else check(db.update("UPDATE doctor_profile SET description=?,revision=revision+1,updated_at=? WHERE doctor_id=? AND revision=?",
                intro,now,bio.doctorId(),bio.revision())==1,"介绍已变化，请重新加载");
        audit.event(null,a.signature(),"更新出诊介绍 · 医生 "+bio.doctorId(),now);
    }
    @Transactional public void rate(Actor a,long id,Rating r) {
        own(a,r.patientId());
        Visit v=found(visits.lock(id)); a.checkVisit(v);
        check("FINISHED".equals(v.visitState),"请在结诊后评价");
        check(r.score()>=1&&r.score()<=5&&r.topic()!=null&&TOPICS.contains(r.topic()),"请选择体验评分和评价环节");
        check(db.queryForObject("SELECT COUNT(*) FROM visit_feedback WHERE register_id=?",Integer.class,id)==0,"本次就诊已评价");
        db.update("""
            INSERT INTO visit_feedback(register_id,patient_id,doctor_id,score,topic,submitted_at)
            VALUES(?,?,?,?,?,?)
            """,id,v.patientId,v.doctorId,r.score(),r.topic(),LocalDateTime.now());
    }
    public List<Statistics> statistics(Actor a,LocalDate from, LocalDate to) {
        a.require(MANAGER);
        check(!from.isAfter(to)&&!from.plusDays(365).isBefore(to),"请选择一年内的评价区间");
        return db.query("""
            SELECT d.dept_name,e.realname,f.topic,f.score,COUNT(*) FROM visit_feedback f
            JOIN employee e ON e.id=f.doctor_id JOIN department d ON e.department_id=d.id
            WHERE f.submitted_at>=? AND f.submitted_at<?
            GROUP BY d.dept_name,e.id,e.realname,f.topic,f.score ORDER BY d.dept_name,e.realname,f.topic,f.score
            """,(r,i)->new Statistics(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getLong(5)),
            from.atStartOfDay(),to.plusDays(1).atStartOfDay());
    }
}

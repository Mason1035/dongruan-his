package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/governance")
public class GovernanceController {
    private final Access access;
    private final HttpServletRequest request;
    private final JdbcTemplate db;
    private final ApiMeter meter;
    private final ClinicPolicy policy;
    private final IdentityDirectory log;
    GovernanceController(Access access,HttpServletRequest request,JdbcTemplate db,ApiMeter meter,ClinicPolicy policy,IdentityDirectory log){
        this.access=access; this.request=request; this.db=db; this.meter=meter; this.policy=policy; this.log=log;
    }
    private Actor root(){
        Actor a=access.current(request);ClinicPolicy.root(a);return a;
    }
    public record Active(String account,String portal,String role,int count,LocalDateTime until,int revision) {}
    public record Revocation(String account,String portal,int expectedCount,int revision,LocalDateTime until,String reason) {}
    public record Change(long id,String account,String beforeRole,String afterRole,Integer beforeDoctor,Integer afterDoctor,
          Integer beforeEnabled,boolean enabled,String beforeUnit,String unit,String operator,LocalDateTime time,int version,boolean reset) {}
    public record Log(long id,String actor,String action,LocalDateTime time) {}
    private static final String LIVE = """
        FROM login_session s
        LEFT JOIN staff_account a ON s.owner_id IS NULL AND s.account_no=a.staff_no
        LEFT JOIN card_security c ON s.owner_id=c.card_id
        WHERE s.expires_second>? AND
          ((s.owner_id IS NULL AND a.enabled=1 AND a.revision=s.auth_revision)
          OR (s.owner_id IS NOT NULL AND COALESCE(c.revision,0)=s.auth_revision AND
             (s.owner_id=s.card_id OR EXISTS (SELECT 1 FROM family_grant g WHERE g.owner_id=s.owner_id AND g.member_id=s.card_id))))
        """;
    @GetMapping("/monitor")
    public RestBean<Object> health(){
        root();
        long start=System.nanoTime();
        int active=db.queryForObject("SELECT COUNT(*) "+LIVE,Integer.class,Instant.now().getEpochSecond());
        long latency=(System.nanoTime()-start)/1_000_000;
        int failures=db.queryForObject("""
            SELECT COUNT(*) FROM identity_event WHERE action_name='登录失败' AND happened_at>=?
            """,Integer.class,LocalDateTime.now().minusMinutes(15));
        return new RestBean<>(Map.of("captured",LocalDateTime.now(),"api",meter.snapshot(),"active",active,"queryMillis",latency,
            "recentFailures",failures,"rules",policy.values(),"pendingOrders",db.queryForObject(
            "SELECT COUNT(*) FROM expense_records WHERE pay_state='PENDING'",Integer.class)));
    }
    @PutMapping("/rules") public RestBean<Object> update(@RequestBody ClinicPolicy.Input rule) {
        policy.update(root(),rule);return new RestBean<>(true);
    }
    @GetMapping("/logins") public RestBean<Object> logins(@RequestParam(defaultValue="") String account){
        root();
        String query=clean(account,24,"工号或卡号").toUpperCase(Locale.ROOT);
        return new RestBean<>(db.query("""
            SELECT s.account_no,s.portal,COALESCE(a.role_code,'PATIENT'),COUNT(*),MAX(s.expires_second),s.auth_revision
            """+LIVE+"""
             AND (?='' OR s.account_no=?)
             GROUP BY s.account_no,s.portal,a.role_code,s.auth_revision
             ORDER BY MAX(s.expires_second) DESC LIMIT 150
            """,(r,i)->new Active(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),
                LocalDateTime.ofInstant(Instant.ofEpochSecond(r.getLong(5)),ZoneId.systemDefault()),r.getInt(6)),
                Instant.now().getEpochSecond(),query,query));
    }
    @PostMapping("/revoke") @Transactional public RestBean<Object> revoke(@RequestBody Revocation r){
        Actor a=root();
        String no=required(r.account(),24,"工号或卡号"),reason=required(r.reason(),42,"下线原因");
        check(!a.account().equals(no) && !"ROOT".equals(no),"不得在此注销当前管理员");
        check(r.portal()!=null && Set.of("","patient","admin","workbench").contains(r.portal())&&r.expectedCount()>0
                &&r.until()!=null,"请重新选择登录记录");
        long now=Instant.now().getEpochSecond(),end=r.until().atZone(ZoneId.systemDefault()).toEpochSecond();
        List<Long> timestamps=db.query("""
            SELECT expires_second FROM login_session WHERE account_no=? AND portal=? AND auth_revision=?
            AND expires_second>? FOR UPDATE
            """,(rs,n)->rs.getLong(1),no,r.portal(),r.revision(),now);
        check(timestamps.size()==r.expectedCount() && Collections.max(timestamps)==end,"登录记录已变化，请刷新后再次核对");
        int deleted=db.update("""
            DELETE FROM login_session WHERE account_no=? AND portal=? AND auth_revision=?
            AND expires_second>? AND expires_second<=?
            """,no,r.portal(),r.revision(),now,end);
        check(deleted==r.expectedCount(),"登录记录已变化");
        log.log(a.signature(),"注销登录 "+no+" · "+r.portal()+" · "+deleted+" 个 · "+reason);
        return new RestBean<>(deleted);
    }
    @GetMapping("/events") public RestBean<Object> logs(@RequestParam LocalDate from,@RequestParam LocalDate to,
            @RequestParam(defaultValue="") String term,@RequestParam(defaultValue="all") String category,
            @RequestParam(defaultValue="0") long before) {
        root();
        check(!to.isBefore(from)&&!from.plusDays(92).isBefore(to)&&before>=0,"请选择最多 93 天的日志区间");
        String match=clean(term,48,"检索条件");
        String type=switch(category){
            case "all" -> "";
            case "login" -> " AND action_name LIKE '%登录%' ";
            case "failure" -> " AND action_name='登录失败' ";
            case "staff" -> " AND action_name LIKE '%工号%' ";
            case "settings" -> " AND (action_name LIKE '调整 %' OR action_name LIKE '%公告%') ";
            default -> throw new Fault(400,"请选择日志类型");
        };
        return new RestBean<>(db.query("""
            SELECT id,actor,action_name,happened_at FROM identity_event WHERE happened_at>=? AND happened_at<?
            AND (LOCATE(?,actor)>0 OR LOCATE(?,action_name)>0) AND id<?
            """+type+" ORDER BY id DESC LIMIT 100",
            (r,n)->new Log(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,LocalDateTime.class)),
            from.atStartOfDay(),to.plusDays(1).atStartOfDay(),match,match,before==0?Long.MAX_VALUE:before));
    }
    @GetMapping("/changes") public RestBean<Object> changes(@RequestParam(defaultValue="") String account){
        root();
        String no=clean(account,24,"工号").toUpperCase(Locale.ROOT);
        return new RestBean<>(db.query("""
            SELECT * FROM staff_change WHERE ?='' OR staff_no=? ORDER BY id DESC LIMIT 150
            """,(r,n)->new Change(r.getLong("id"),r.getString("staff_no"),r.getString("previous_role"),
                   r.getString("new_role_code"),r.getObject("previous_doctor",Integer.class),r.getObject("current_doctor",Integer.class),
                   r.getObject("previous_enabled",Integer.class),r.getBoolean("current_enabled"),r.getString("previous_unit"),
                   r.getString("current_unit"),r.getString("changed_by"),r.getObject("changed_at",LocalDateTime.class),
                   r.getInt("version_no"),r.getBoolean("reset_flag")),no,no));
    }
}

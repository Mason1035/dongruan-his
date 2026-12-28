package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The device row is the serialization point for a room's half-open time intervals. */
@Service
public class ExamResources {
    @org.springframework.beans.factory.annotation.Autowired ClinicPolicy policy;
    private final JdbcTemplate db;
    private final AuditMapper audit;
    private final ServiceMapper services;
    ExamResources(JdbcTemplate db, AuditMapper audit, ServiceMapper services) {
        this.db = db;
        this.audit = audit;
        this.services = services;
    }

    public record Device(String code, String name, String room, int minutes, int openHour, int closeHour,
            boolean enabled, int revision, String briefing, int serviceId) {}
    public record Busy(String code,LocalDateTime start, LocalDateTime end) {}
    public record Availability(List<Device> devices, List<Busy> busy) {}
    private static final RowMapper<Device> DEVICE = (r,n)->new Device(r.getString("code"),r.getString("display_name"),
            r.getString("room"),r.getInt("minutes"),r.getInt("open_hour"),r.getInt("close_hour"),
            r.getBoolean("enabled"),r.getInt("revision"),r.getString("briefing"),r.getInt("service_id"));

    @Transactional(readOnly = true)
    public Availability availability(Actor a, LocalDate day, int service) {
        a.require(CHECK,PATIENT);
        LocalDate today = LocalDate.now();
        check(!day.isBefore(today) && !day.isAfter(today.plusDays(30)), "请选择今日至未来 30 天的日期");
        boolean all = a.may(CHECK) && service==0;
        if (!all) check(services.service(service,"CHECK")!=null, "未找到该检查项目");
        var devices = all ? db.query("SELECT * FROM clinical_device ORDER BY code", DEVICE)
                : db.query("SELECT * FROM clinical_device WHERE enabled=1 AND service_id IN (0,?) ORDER BY code", DEVICE, service);
        // No personal information, order identifiers or check-in status in the availability response.
        var busy = db.query("""
            SELECT device_code,starts_at,ends_at FROM clinical_device_booking b
            JOIN clinical_device d ON d.code=b.device_code
            WHERE b.active=1 AND b.starts_at<? AND b.ends_at>?
            AND (?=1 OR (d.enabled=1 AND d.service_id IN (0,?))) ORDER BY b.starts_at
            """,(r,n)->new Busy(r.getString(1),r.getObject(2,LocalDateTime.class),
                r.getObject(3,LocalDateTime.class)),day.plusDays(1).atStartOfDay(),day.atStartOfDay(),all?1:0,service);
        return new Availability(devices, busy);
    }

    @Transactional
    public void save(Actor a, Device d) {
        a.require(CHECK);
        policy.guard(a,"DEVICES");
        String code = required(d.code(),20,"设备编号").toUpperCase(Locale.ROOT);
        check(code.matches("[A-Z0-9][A-Z0-9_-]{1,19}"), "设备编号请填写 2 至 20 位字母、数字、下划线或短横线");
        String name = required(d.name(),48,"设备名称"), room = required(d.room(),60,"登记位置");
        String brief = clean(d.briefing(),300,"预约提示");
        check(d.minutes()>=5 && d.minutes()<=120 && d.minutes()%5==0, "时长应为 5 到 120 分钟的 5 分钟倍数");
        check(d.openHour()>=0 && d.closeHour()<=24 && (d.closeHour()-d.openHour())*60>=d.minutes(),
                "开放起止时间有误或不足一个时段");
        check(d.serviceId()==0 || services.service(d.serviceId(),"CHECK")!=null,"请选择在用的检查项目");
        if (d.revision()==0) {
            db.update("""
                INSERT INTO clinical_device(code,display_name,room,minutes,open_hour,close_hour,enabled,
                   revision,briefing,service_id) VALUES (?,?,?,?,?,?,?,1,?,?)
                """, code,name,room,d.minutes(),d.openHour(),d.closeHour(),d.enabled()?1:0,brief,d.serviceId());
        } else {
            Device old = found(db.query("SELECT * FROM clinical_device WHERE code=? FOR UPDATE",DEVICE,code)
                    .stream().findFirst().orElse(null));
            check(old.revision()==d.revision() && d.revision()<Integer.MAX_VALUE,"设备设置已更新，请重新载入");
            check(db.query("SELECT order_id FROM clinical_device_booking WHERE device_code=? AND active=1 LIMIT 1 FOR UPDATE",
                    (rs,n)->rs.getLong(1),code).isEmpty(), "设备仍有登记或预约，请先完成检查或改约");
            db.update("""
                UPDATE clinical_device SET display_name=?,room=?,minutes=?,open_hour=?,close_hour=?,enabled=?,
                    revision=revision+1,briefing=?,service_id=? WHERE code=?
                """,name,room,d.minutes(),d.openHour(),d.closeHour(),d.enabled()?1:0,brief,d.serviceId(),code);
        }
        audit.event(null,a.signature(),"更新检查设备 · "+code,LocalDateTime.now());
    }

    // Caller holds the visit (and patient), then order, then workflow lock.
    void book(Item o, String requested, Integer revision, LocalDateTime at) {
        List<Device> devices = requested == null ?
                db.query("SELECT * FROM clinical_device WHERE enabled=1 AND service_id IN (0,?) ORDER BY code FOR UPDATE",
                    DEVICE,o.itemId) :
                db.query("SELECT * FROM clinical_device WHERE enabled=1 AND service_id IN (0,?) AND code=? FOR UPDATE",
                    DEVICE,o.itemId,requested);
        check(!devices.isEmpty(),"未找到可用设备，请刷新预约时间");
        long patient = found(db.queryForObject("SELECT patient_id FROM register WHERE id=?",Long.class,o.registerId));
        for (Device d : devices) {
            if (revision!=null) check(d.revision()==revision,"设备信息已变化，请重新选择");
            LocalDateTime end = at.plusMinutes(d.minutes());
            if (at.getHour()<d.openHour() || (!(d.openHour()==0 && d.closeHour()==24)
                    && end.isAfter(at.toLocalDate().atStartOfDay().plusHours(d.closeHour()))))
                continue;
            boolean conflict = !db.query("""
                SELECT order_id FROM clinical_device_booking
                WHERE device_code=? AND active=1 AND order_id<>? AND starts_at<? AND ends_at>?
                LIMIT 1 FOR UPDATE
                """,(rs,n)->rs.getLong(1),d.code(),o.id,end,at).isEmpty();
            if (conflict) continue;
            check(db.query("""
                SELECT order_id FROM clinical_device_booking WHERE patient_id=? AND active=1
                    AND order_id<>? AND starts_at<? AND ends_at>? LIMIT 1 FOR UPDATE
                """,(rs,n)->rs.getLong(1),patient,o.id,end,at).isEmpty(),"该就诊人同时段已有其他检查，请另选时间");
            db.update("""
                INSERT INTO clinical_device_booking(order_id,patient_id,device_code,device_name,room_name,
                    starts_at,ends_at,briefing,active)
                VALUES(?,?,?,?,?,?,?,?,1)
                ON DUPLICATE KEY UPDATE device_code=?,device_name=?,room_name=?,starts_at=?,ends_at=?,
                    briefing=?,active=1,checked_at=NULL,called_at=NULL
                """,o.id,patient,d.code(),d.name(),d.room(),at,end,d.briefing(),
                    d.code(),d.name(),d.room(),at,end,d.briefing());
            return;
        }
        throw new Fault(409,"该时间未开放或设备预约已满，请刷新后另选时段");
    }

    void arrive(long orderId, LocalDateTime now) {
        db.update("UPDATE clinical_device_booking SET checked_at=? WHERE order_id=? AND active=1",now,orderId);
    }
    void call(long orderId, LocalDateTime now) {
        db.update("UPDATE clinical_device_booking SET called_at=? WHERE order_id=? AND active=1",now,orderId);
    }
    void release(long orderId) {
        db.update("UPDATE clinical_device_booking SET active=0 WHERE order_id=? AND active=1",orderId);
    }
    void specimen(Actor a, long orderId, String barcode, String action, String reason, LocalDateTime now) {
        db.update("""
            INSERT INTO specimen_action(order_id,barcode,action_name,reason,recorded_by,recorded_at)
            VALUES(?,?,?,?,?,?)
            """,orderId,barcode,action,reason,a.account(),now);
    }
    public record SampleEvent(String barcode, String action, String reason, String staff, LocalDateTime at) {}
    public List<SampleEvent> trace(Actor a, long orderId) {
        a.require(LAB);
        return db.query("""
            SELECT barcode,action_name,reason,recorded_by,recorded_at FROM specimen_action
            WHERE order_id=? ORDER BY id
            """,(rs,n)->new SampleEvent(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getObject(5,LocalDateTime.class)),orderId);
    }
}

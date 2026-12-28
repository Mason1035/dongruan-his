package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class OperationsTrajectoryTest extends ClinicSupport {
    @Autowired JdbcTemplate db;
    private static final String API = "/admin/operations/trajectory?first=2020-06-01&last=2020-06-02";

    @Test void enforcesRangeScopeAndMissingValues() throws Exception {
        for (String role : new String[]{"DOCTOR","REG","PATIENT"})
            expect(role(role),"GET",API,null,403);
        String manager=role("M001");
        expect(manager,"GET",API+"&departmentId=-1",null,400);
        expect(manager,"GET",API.replace("06-02","05-02"),null,400);
        expect(manager,"GET",API.replace("06-02","07-02"),null,400);
        var empty=get(role("ROOT"),API);
        assertThat(empty.at("/daily").size()).isEqualTo(2);
        assertThat(empty.at("/summary/visits").intValue()).isZero();
        assertThat(empty.at("/summary/capacity").intValue()).isZero();
        assertThat(empty.at("/summary/journey/minutes").isNull()).isTrue();
        assertThat(empty.at("/channels").isEmpty()).isTrue();
    }

    private void visit(int n,int doctor,String state) {
        db.update("""
            INSERT INTO register(id,patient_id,doctor_id,visit_day,queue_no,visit_state,arrived_at,started_at,ended_at,updated_at)
            VALUES(?,101,?,'2020-06-01',?,?,'2020-05-31 10:00:00','2020-06-01 08:20:00',
              '2020-06-01 09:02:30','2020-06-01 09:02:30')
            """,n,doctor,n,state);
        db.update("""
            INSERT INTO visit_booking(register_id,slot_code,channel_name,checked_in_at,registration_fee)
            VALUES(?,'08:00','ONLINE',?,2000)
            """,n,state.equals("FINISHED") ? "2020-06-01 08:05:00" : null);
    }
    private void settle(int registration,int order,int amount,String date) {
        db.update("""
            INSERT INTO expense_records(register_id,order_id,amount,method,actor,pay_channel,created_at)
            VALUES(?,?,?,'TEST','不应返回经办人','CASH',?)
            """,registration,order,amount,date);
    }
    private void procedure(int id,String kind,String state,String time) {
        db.update("""
            INSERT INTO care_order(id,register_id,item_id,item_name,quantity,unit_price,instruction,
              kind,order_state,created_at,updated_at)
            VALUES(?,84001,5,'不应返回项目名',1,500,'不应返回医嘱',?,?,'2020-06-01 08:21:00',?)
            """,id,kind,state,time);
        settle(84001,id,500,"2020-06-01 08:25:00");
    }

    @Test void scopedSettlementWorkloadAndJourneyUseDistinctSources() throws Exception {
        int dept=db.queryForObject("SELECT department_id FROM employee WHERE id=1",Integer.class);
        int other=db.queryForObject("SELECT MIN(id) FROM employee WHERE department_id<>?",Integer.class,dept);
        visit(84001,1,"FINISHED");
        visit(84002,1,"NO_SHOW");
        visit(84003,1,"CANCELLED");
        visit(84004,other,"FINISHED");
        db.update("INSERT INTO scheduling(doctor_id,visit_day,quota) VALUES(1,'2020-06-01',8),(1,'2020-06-02',9)");
        db.update("""
            INSERT INTO clinic_closure(doctor_id,visit_day,suspended,reason,revision,updated_at)
            VALUES(1,'2020-06-02',1,'停诊',1,CURRENT_TIMESTAMP)
            """);
        for (String state : new String[]{"BOOKED","EXPIRED","WAITING","OFFERED"})
            db.update("""
                INSERT INTO booking_wait(patient_id,doctor_id,visit_day,slot_code,wait_state,created_at,updated_at)
                VALUES(100,1,'2020-06-01','08:00',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """,state);
        settle(84001,0,2000,"2020-06-01 07:00:00");
        settle(84001,0,1200,"2020-05-31 07:00:00");
        settle(84001,0,1510,"2019-06-01 07:00:00");
        settle(84004,0,2000,"2020-06-01 07:00:00");
        procedure(85101,"CHECK","DONE","2020-06-01 08:44:00");
        procedure(85102,"LAB","DONE","2020-06-01 08:45:00");
        procedure(85103,"RX","RETURNED","2020-06-02 09:55:00");
        procedure(85104,"LAB","DONE","2020-06-01 08:00:00"); // invalid chronology omitted
        settle(84001,85103,-500,"2020-06-02 09:55:00");
        db.update("""
            INSERT INTO drug_transaction(drug_id,order_id,delta,reason,actor,created_at) VALUES
            (5,85103,-1,'发药','药师','2020-06-01 08:49:00'),
            (5,85103,-1,'发药','药师','2020-06-01 08:49:01'),
            (5,85103,2,'退药','药师','2020-06-02 09:55:00')
            """);
        String token=role("M001");
        var report=get(token,API+"&departmentId="+dept);
        assertThat(report.toString()).doesNotContain("patientId","registerId","orderId","tradeNo","actor","不应返回");
        var p=report.get("summary");
        assertThat(p.get("visits").intValue()).isEqualTo(2);
        assertThat(p.get("arrived").intValue()).isOne();
        assertThat(p.get("cancelled").intValue()).isOne();
        assertThat(p.get("noShows").intValue()).isOne();
        assertThat(p.get("capacity").intValue()).isEqualTo(8);
        assertThat(p.get("slotsUsed").intValue()).isEqualTo(2);
        assertThat(p.get("requests").intValue()).isEqualTo(4);
        for (String key : new String[]{"converted","expired","offers","refundCount","finished"})
            assertThat(p.get(key).intValue()).isOne();
        assertThat(p.get("grossFen").intValue()).isEqualTo(4000);
        assertThat(p.get("netFen").intValue()).isEqualTo(3500);
        assertThat(p.at("/journey/minutes").asDouble()).isEqualTo(57.5);
        assertThat(p.at("/encounter/minutes").asDouble()).isEqualTo(42.5);
        assertThat(p.at("/waitTime/minutes").asDouble()).isEqualTo(15);
        assertThat(p.at("/imaging/minutes").asDouble()).isEqualTo(19);
        assertThat(p.at("/lab/minutes").asDouble()).isEqualTo(20);
        assertThat(p.at("/pharmacy/minutes").asDouble()).isEqualTo(24);
        assertThat(p.at("/pharmacy/samples").intValue()).isOne();
        assertThat(report.at("/channels/0/refundFen").intValue()).isEqualTo(500);
        assertThat(report.at("/daily/1/data/netFen").intValue()).isEqualTo(-500);
        assertThat(report.at("/doctors/0/data/netFen").intValue()).isEqualTo(3500);
        assertThat(report.at("/previous/netFen").intValue()).isEqualTo(1200);
        assertThat(report.at("/lastYear/netFen").intValue()).isEqualTo(1510);
        assertThat(get(token,API).at("/summary/netFen").intValue()).isEqualTo(5500);
    }
}

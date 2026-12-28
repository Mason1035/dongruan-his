package cn.dongruan.his;
import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClinicPolicy {
    public record Rule(String key,String label,Role role,int min,int max,int initial) {
        Rule(String key,String label,Role role){ this(key,label,role,0,1,1); }
    }
    public record Value(Rule spec,int value,int revision,String operator,LocalDateTime updatedAt) {}
    public record Input(String key,Integer value,int revision,String reason) {}

    private static final List<Rule> RULES=List.of(
        new Rule("SCHEDULE","调整出诊限额",MANAGER),
        new Rule("CLOSURE","临时停诊与复诊",MANAGER),
        new Rule("PRICE","调整药品单价",MANAGER),
        new Rule("PURCHASE_REVIEW","审批采购申请",MANAGER),
        new Rule("PROFILE","维护出诊介绍",MANAGER),
        new Rule("REFUND","窗口项目退费",REG),
        new Rule("TRIAGE_SKIP","分诊台过号重排",NURSE),
        new Rule("RX_GROUP","使用组合处方开立医嘱",DOCTOR),
        new Rule("DEVICES","管理检查设备排班",CHECK),
        new Rule("CHECK_QUICK","检查快捷录入",CHECK),
        new Rule("LAB_QUICK","检验快捷录入",LAB),
        new Rule("TREAT_QUICK","处置快捷录入",TREAT),
        new Rule("STOCK_ADJUST","药品手工出入库",PHARMACY),
        new Rule("PURCHASE","发起药品采购",PHARMACY),
        new Rule("DRUG_CREATE","新增药品",PHARMACY),
        new Rule("RETURN_DRUG","退药退款",PHARMACY),
        new Rule("HOLD_MINUTES","新候补名额保留上限（分钟）",null,2,30,10),
        new Rule("BUSY_QUEUE","候诊拥挤提示人数",null,2,100,10)
    );
    private final JdbcTemplate db;
    private final IdentityDirectory log;
    ClinicPolicy(JdbcTemplate db,IdentityDirectory log){this.db=db;this.log=log;}
    static void root(Actor a){
        if(a.role()!=ADMIN || !"ROOT".equals(a.account()))throw new Fault(403,"该操作仅限超级管理员");
    }
    private Rule find(String key){
        return RULES.stream().filter(r->r.key().equals(key)).findFirst()
            .orElseThrow(()->new Fault(400,"未知的配置项"));
    }
    private int value(Rule rule) {
        return db.query("SELECT rule_value FROM clinic_rule WHERE rule_key=?",
            r->r.next()?r.getInt(1):rule.initial(),rule.key());
    }
    public int holdMinutes(){return value(find("HOLD_MINUTES"));}
    // A restriction may only narrow the original business permission. Unrelated roles never inherit it.
    void guard(Actor actor,String key){
        Rule rule=find(key);
        if(actor.role()==ADMIN)return;
        if(rule.role()!=actor.role() || value(rule)!=1)throw new Fault(403,"当前岗位未开放「"+rule.label()+"」，请联系管理员");
    }
    List<Value> values(){
        Map<String,Value> saved=new HashMap<>();
        db.query("SELECT rule_key,rule_value,revision,updated_by,updated_at FROM clinic_rule",
            (org.springframework.jdbc.core.RowCallbackHandler) r->{
                String key=r.getString(1);
                saved.put(key,new Value(null,r.getInt(2),r.getInt(3),r.getString(4),r.getObject(5,LocalDateTime.class)));
            });
        return RULES.stream().map(r->{
            var present=saved.get(r.key());
            return present==null?new Value(r,r.initial(),0,null,null)
                :new Value(r,present.value(),present.revision(),present.operator(),present.updatedAt());
        }).toList();
    }
    public void brief(Actor actor,Map<String,Object> board){
        Map<String,Integer> params=new HashMap<>();
        List<String> restricted=new ArrayList<>();
        for(Value val:values()){
            Rule spec=val.spec();
            if(spec.role()==null)params.put(spec.key(),val.value());
            else if(spec.role()==actor.role()&&val.value()==0)restricted.add(spec.key());
        }
        board.put("parameters",params);
        board.put("restricted",restricted);
        if(!restricted.isEmpty())board.put("restrictedLabels",restricted.stream().map(k->find(k).label()).toList());
    }
    @Transactional public void update(Actor a,Input input){
        root(a);
        Rule spec=find(input.key());
        String why=required(input.reason(),42,"调整原因");
        check(input.value()!=null&&input.value()>=spec.min()&&input.value()<=spec.max(),"设置值超出允许范围");
        check(input.revision()>=0&&input.revision()<Integer.MAX_VALUE,"请重新载入版本");
        var old=value(spec);
        check(old!=input.value(),"配置未变化，请刷新核对");
        if(input.revision()==0) db.update("""
            INSERT INTO clinic_rule(rule_key,rule_value,revision,updated_by,updated_at)
            VALUES(?,?,1,?,?)
            """,spec.key(),input.value(),a.account(),LocalDateTime.now());
        else check(db.update("""
            UPDATE clinic_rule SET rule_value=?,revision=revision+1,updated_by=?,updated_at=?
            WHERE rule_key=? AND revision=?
            """,input.value(),a.account(),LocalDateTime.now(),spec.key(),input.revision())==1,"设置已变化，请重新载入");
        log.log(a.signature(),"调整 "+spec.label()+" · "+old+" → "+input.value()+" · "+why);
    }
}

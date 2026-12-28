package cn.dongruan.his;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** First install only. Business keys match the R6 catalogue; IDs in existing databases are never rewritten. */
@Component
class TrainingCatalog {
    record Product(String code,String name,String spec,String unit,int priceFen,String manufacturer,
                   String drugType,String drugDosage,String mnemonicCode,String batchCode,
                   int quantity,int thresholdQty,LocalDate expirationDate,String source) {}
    record Data(Map<String,List<String>> sources,List<Product> items) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    TrainingCatalog(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}

    List<Product> populate(boolean sample) {
        Data data;
        try(var input=new ClassPathResource("training-catalog.json").getInputStream()) {
            data=json.readValue(input,Data.class);
        } catch (IOException e) {throw new IllegalStateException("药品目录无法读取",e);}
        List<Object[]> drugs=new ArrayList<>(),stock=new ArrayList<>(),batches=new ArrayList<>();
        Set<String> codes=new HashSet<>(),lots=new HashSet<>();
        for (Product p:data.items) {
            if(!codes.add(p.code)||p.priceFen<1||p.quantity<0||p.thresholdQty<0||
                    !data.sources.containsKey(p.source)||!p.batchCode.startsWith("SIM-")||!lots.add(p.batchCode))
                throw new IllegalStateException("药品目录校验失败");
            int id=drugs.size()+1;
            int n=sample && !p.expirationDate.isBefore(LocalDate.now())?p.quantity:0;
            drugs.add(new Object[]{id,p.code,p.name,p.spec,p.unit,BigDecimal.valueOf(p.priceFen,2),p.manufacturer,
                    p.mnemonicCode,p.drugType,p.drugDosage});
            stock.add(new Object[]{id,n,p.thresholdQty,p.expirationDate});
            if(sample)batches.add(new Object[]{id,p.batchCode,p.expirationDate,n});
        }
        db.batchUpdate("""
            INSERT INTO drug_info(id,drug_code,drug_name,drug_format,drug_unit,drug_price,manufacturer,
                mnemonic_code,drug_type,drug_dosage) VALUES(?,?,?,?,?,?,?,?,?,?)
            """,drugs);
        db.batchUpdate("INSERT INTO drug_inventory(drug_id,quantity,threshold_qty,expiration_date) VALUES(?,?,?,?)",stock);
        if(sample)db.batchUpdate("INSERT INTO drug_batch(drug_id,batch_code,expires_on,quantity) VALUES(?,?,?,?)",batches);
        return data.items;
    }

    void seedDocuments() {
        db.update("""
            INSERT INTO order_document(order_id,payload)
            SELECT id,? FROM care_order WHERE kind='RX'
            ""","""
            {"usage":{"route":"课堂示例","dose":"模拟单次量","frequency":"仅供演练","days":1},"readings":[],"author":"演示数据"}
            """);
        db.update("""
            INSERT INTO rx_step(order_id,rx_stage,note_revision)
            SELECT id,CASE order_state WHEN 'DONE' THEN 'DISPENSED' WHEN 'PAID' THEN 'REVIEW' ELSE 'ISSUED' END,1
            FROM care_order WHERE kind='RX'
            """);
    }
}

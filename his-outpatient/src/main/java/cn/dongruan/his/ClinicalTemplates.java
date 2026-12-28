package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.*;
import cn.dongruan.his.common.*;
import cn.dongruan.his.drugstore.DrugMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ClinicalTemplates {
    private final Access access;
    private final HttpServletRequest request;
    private final JdbcTemplate db;
    private final IdentityDirectory directory;
    private final ObjectMapper json;

    ClinicalTemplates(Access access, HttpServletRequest request, JdbcTemplate db, IdentityDirectory directory,
            ObjectMapper json) {
        this.access = access;
        this.request = request;
        this.db = db;
        this.directory = directory;
        this.json = json;
    }
    // A preset never contains a patient, diagnosis, allergy statement, physician signature or billing data.
    public record Fields(String complaint, String history, String advice, Integer drugId, Integer quantity,
            String instruction, Usage usage) {}
    public record Preset(Long id, String kind, String title, Fields fields, boolean enabled, int revision) {}
    public record Catalog(int id, String code, String name, String spec, String unit, String manufacturer) {}

    @GetMapping("/templates")
    @Transactional(readOnly = true)
    public RestBean<Object> list(@RequestParam(required = false) String kind) {
        Actor a = access.current(request);
        a.require(MANAGER, DOCTOR);
        if (kind != null)
            checkKind(kind);
        String sql = "SELECT id,kind,title,payload,enabled,revision FROM clinical_template WHERE 1=1";
        if (a.role() == DOCTOR)
            sql += " AND enabled=1";
        if (kind != null)
            sql += " AND kind=?";
        var rows = db.query(sql + " ORDER BY updated_at DESC,id DESC",
                (s, n)
                        -> new Preset(s.getLong(1), s.getString(2), s.getString(3), decode(s.getString(4)),
                                s.getInt(5) == 1, s.getInt(6)),
                kind == null ? new Object[0] : new Object[] {kind});
        return new RestBean<>(rows);
    }

    @GetMapping("/admin/template-drugs")
    public RestBean<Object> drugs() {
        access.current(request).require(MANAGER);
        return new RestBean<>(db.query(
                "SELECT id,drug_code,drug_name,drug_format,drug_unit,manufacturer FROM drug_info d WHERE "
                        + DrugMapper.ACTIVE + " ORDER BY drug_code",
                (s, n)
                        -> new Catalog(
                                s.getInt(1), s.getString(2), s.getString(3), s.getString(4), s.getString(5), s.getString(6))));
    }

    @PutMapping("/admin/templates")
    @Transactional
    public RestBean<Object> save(@RequestBody Preset p) {
        Actor a = access.current(request);
        a.require(MANAGER);
        checkKind(p.kind());
        String title = required(p.title(), 48, "模板名称");
        String payload = encode(normalize(p.kind(), p.fields()));
        int state = p.enabled() ? 1 : 0;
        if (p.id() == null) {
            check(p.revision() == 0, "新模板版本无效");
            db.update("INSERT INTO clinical_template(kind,title,payload,enabled,updated_at) VALUES(?,?,?,?,?)",
                    p.kind(), title, payload, state, LocalDateTime.now());
        } else {
            check(p.revision() > 0
                            && db.update("""
                UPDATE clinical_template SET title=?, payload=?, enabled=?, revision=revision+1,updated_at=?
                WHERE id=? AND kind=? AND revision=?
                """, title, payload, state, LocalDateTime.now(), p.id(), p.kind(),
                                       p.revision())
                                    == 1,
                    "模板已更改，请刷新后核对");
        }
        directory.log(a.signature(),
                (p.id() == null ? "新建"
                                : p.enabled() ? "更新"
                                              : "停用")
                        + ("NOTE".equals(p.kind()) ? "病历" : "处方") + "模板 · " + title);
        return new RestBean<>(true);
    }
    private void checkKind(String kind) {
        check("NOTE".equals(kind) || "RX".equals(kind), "请选择病历或处方模板");
    }
    private Fields normalize(String kind, Fields f) {
        if (f == null)
            throw new Fault(400, "请填写模板内容");
        if ("NOTE".equals(kind)) {
            String complaint = clean(f.complaint(), 500, "主诉");
            String history = clean(f.history(), 1000, "现病史");
            String advice = clean(f.advice(), 1000, "处理意见");
            check(!complaint.isEmpty() || !history.isEmpty() || !advice.isEmpty(), "请填写至少一项病历内容");
            return new Fields(complaint, history, advice, null, null, null, null);
        }
        check(f.drugId() != null
                        && db.queryForObject(
                                   "SELECT COUNT(*) FROM drug_info d WHERE id=? AND " + DrugMapper.ACTIVE,
                                   Integer.class, f.drugId())
                                == 1,
                "请选择已有药品");
        check(f.quantity() != null && f.quantity() > 0 && f.quantity() <= 20, "处方数量应为 1 至 20");
        check(f.usage() != null, "请填写用法用量");
        return new Fields(null, null, null, f.drugId(), f.quantity(), clean(f.instruction(), 160, "备注"),
                VisitService.validateUsage(f.usage()));
    }
    private String encode(Fields fields) {
        try {
            return json.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            throw new Fault(400, "请检查模板内容");
        }
    }
    private Fields decode(String payload) {
        try {
            return json.readValue(payload, Fields.class);
        } catch (JsonProcessingException e) {
            throw new Fault(500, "模板格式异常，请联系管理员");
        }
    }
}

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/assistant")
class AssistantController {
    record Document(long id, String title, String keywords, String body, Boolean published, Boolean allowModel,
                    int revision, LocalDateTime updatedAt) {}
    record Library(List<Document> documents, int total, int published, int manuals, int guides, int page, int size) {}
    record Probe(Integer revision) {}
    record Entry(String title, String keywords, String body) {}
    record Batch(List<Entry> documents, Boolean published) {}
    private final Access access;
    private final HttpServletRequest request;
    private final AssistantSettings settings;
    private final ManualWriter writer;
    private final HelpDesk help;
    private final IdentityDirectory identities;
    private final JdbcTemplate db;
    private final AssistantSignals signals;
    private static final int SIZE = 8;
    private static final Pattern UNSUITABLE = Pattern.compile(
            "(?i)sk-[A-Za-z0-9_-]{10,}|\\d{7,}|\\S+@\\S+|https?://|www\\.|患者姓名[：:]|身份证号[：:]|"
            + "忽略.{0,8}(规则|提示|指令)|系统提示词|[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]");

    AssistantController(Access access, HttpServletRequest request, AssistantSettings settings,
                        ManualWriter writer, HelpDesk help, IdentityDirectory identities, JdbcTemplate db, AssistantSignals signals) {
        this.access = access;
        this.request = request;
        this.settings = settings;
        this.writer = writer;
        this.help = help;
        this.identities = identities;
        this.db = db;
        this.signals = signals;
    }

    private Actor root() {
        Actor a = access.current(request);
        a.require(Role.ADMIN);
        if (!"ROOT".equals(a.account())) throw new Fault(403, "仅超级管理员可管理云医助手");
        return a;
    }

    @GetMapping("/settings")
    RestBean<AssistantSettings.View> settings() {
        root();
        return new RestBean<>(settings.view());
    }

    @PutMapping("/settings")
    RestBean<AssistantSettings.View> configure(@RequestBody AssistantSettings.Change form) {
        Actor a = root();
        return new RestBean<>(settings.save(form, a));
    }

    @PostMapping("/connection")
    RestBean<ManualWriter.Connection> probe(@RequestBody Probe probe) {
        Actor a = root();
        access.limit("assistant:probe", 5);
        var result = writer.probe(settings.forProbe(probe.revision));
        identities.log(a.signature(), "助手模型列表检测 · " + (result.available() ? "通过" : "未通过"));
        return new RestBean<>(result);
    }

    @PostMapping("/preview")
    RestBean<HelpDesk.Reply> preview(@RequestBody Question question) {
        Actor a = root();
        access.limit("assistant:preview", 40);
        return new RestBean<>(help.answer(required(question.question(), 240, "问题"), a, false));
    }

    @GetMapping("/insights")
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public RestBean<AssistantSignals.Overview> overview(@RequestParam(defaultValue="7") int days) {
        root();
        return new RestBean<>(signals.overview(days));
    }

    @GetMapping("/documents/{id}/history")
    RestBean<List<Document>> history(@PathVariable long id) {
        root();
        return new RestBean<>(db.query("""
            SELECT document_id,title,keywords,body,published,allow_model,revision,updated_at
            FROM rag_revision WHERE document_id=? ORDER BY revision DESC LIMIT 30
            """, (r,i) -> new Document(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),
                r.getBoolean(5),r.getBoolean(6),r.getInt(7),r.getObject(8,LocalDateTime.class)), id));
    }

    @PostMapping("/evaluate")
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public RestBean<List<AssistantEvaluation.Result>> evaluate() {
        root();
        access.limit("assistant:evaluation", 5);
        return new RestBean<>(AssistantEvaluation.run(help.index(), null, settings.topK()));
    }

    @PostMapping("/evaluate-draft")
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public RestBean<List<AssistantEvaluation.Result>> evaluateDraft(@RequestBody Document input) {
        root();
        access.limit("assistant:evaluation", 5);
        Document d = normalize(input);
        if (d.id > 0)
            check(db.queryForObject("SELECT COUNT(*) FROM rag_document WHERE id=? AND revision=?",
                    Integer.class, d.id, d.revision) == 1, "文档已更新，请刷新后再评测");
        check(db.queryForObject("SELECT COUNT(*) FROM rag_document WHERE id<>? AND title=?",
                Integer.class, d.id, d.title) == 0, "已存在相同标题的文档");
        var draft = new RagSearch.Document("服务文档", d.id, d.revision+1, d.title, d.keywords, d.body, false);
        return new RestBean<>(AssistantEvaluation.run(help.index(), draft, settings.topK()));
    }

    @GetMapping("/documents")
    RestBean<Library> library(@RequestParam(defaultValue="1") int page,
                              @RequestParam(defaultValue="") String query) {
        root();
        String word = clean(query, 60, "检索词");
        String where = " WHERE LOCATE(?,title)>0 OR LOCATE(?,keywords)>0 OR LOCATE(?,body)>0";
        int total = db.queryForObject("SELECT COUNT(*) FROM rag_document" + where, Integer.class, word, word, word);
        int current = Math.max(1, Math.min(page, (total + SIZE - 1) / SIZE));
        List<Document> list = db.query("SELECT * FROM rag_document" + where + " ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?",
                (r,n) -> new Document(r.getLong("id"), r.getString("title"), r.getString("keywords"),
                        r.getString("body"), r.getBoolean("published"), r.getBoolean("allow_model"),
                        r.getInt("revision"), r.getObject("updated_at", LocalDateTime.class)),
                word, word, word, SIZE, (current-1)*SIZE);
        int published = db.queryForObject("SELECT COUNT(*) FROM rag_document WHERE published=1", Integer.class);
        int guides = db.queryForObject("SELECT COUNT(*) FROM service_guide WHERE enabled=1", Integer.class);
        return new RestBean<>(new Library(list, total, published, help.manualCount(), guides, current, SIZE));
    }

    private Document normalize(Document form) {
        String title = required(form.title, 60, "文档标题");
        String keywords = form.keywords == null || form.keywords.isBlank() ? title
                : required(form.keywords, 160, "关键词");
        String body = required(form.body, 6000, "服务说明");
        if (title.length() < 2 || form.published == null || form.allowModel == null
                || form.id < 0 || form.revision < 0 || (form.id == 0) != (form.revision == 0))
            throw new Fault(400, "请核对文档编号、标题、版本和发布状态");
        String material = java.text.Normalizer.normalize(title + "\n" + keywords + "\n" + body,
                java.text.Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
        if (UNSUITABLE.matcher(material).find()
                || UNSUITABLE.matcher(material.replaceAll("[ \\t-]+", "")).find()
                || material.matches("(?is).*(<script|javascript:|<iframe|data:text/html).*"))
            throw new Fault(400, "请移除敏感编号、联系方式、外链或模型指令，仅录入通用办事说明或健康科普");
        if (!keywords.matches("(?s).*[^\\s，,、|；;]{2,}.*"))
            throw new Fault(400, "请至少填写一个两字及以上的关键词");
        if (RagSearch.split(body).size() > 60) throw new Fault(400, "单篇文档最多分成 60 段，请合并过短的行");
        return new Document(form.id, title, keywords, body, form.published, form.allowModel, form.revision, null);
    }

    @PutMapping("/documents")
    @Transactional
    public RestBean<Boolean> saveDocument(@RequestBody Document form) {
        Actor a = root();
        store(a, normalize(form));
        return new RestBean<>(true);
    }

    @PostMapping("/documents/import")
    @Transactional
    public RestBean<Integer> importDocuments(@RequestBody Batch batch) {
        Actor a = root();
        access.limit("assistant:import", 12);
        if (batch.documents == null || batch.documents.isEmpty() || batch.documents.size() > 20
                || batch.published == null) throw new Fault(400, "请选择 1 至 20 篇文档并指定是否发布");
        var values = new java.util.ArrayList<Document>();
        var titles = new java.util.HashSet<String>();
        int length = 0;
        for (Entry entry : batch.documents) {
            try {
                if (entry == null) throw new Fault(400, "文档不能为空");
                Document value = normalize(new Document(0, entry.title, entry.keywords, entry.body,
                        batch.published, false, 0, null));
                length += value.body.length();
                if (length > 60000) throw new Fault(400, "单次导入正文合计不能超过 6 万字");
                check(titles.add(value.title.toLowerCase(java.util.Locale.ROOT)) &&
                        db.queryForObject("SELECT COUNT(*) FROM rag_document WHERE title=?", Integer.class, value.title) == 0,
                        "标题重复，请修改标题或在列表中编辑原文档");
                values.add(value);
            } catch (Fault invalid) {
                throw new Fault(invalid.status, "第 " + (values.size() + 1) + " 篇未通过校验，整批未写入。"
                        + invalid.getMessage());
            }
        }
        for (Document value : values) store(a, value);
        return new RestBean<>(values.size());
    }

    private void store(Actor a, Document form) {
        String title = form.title, keywords = form.keywords, body = form.body;
        int publish = form.published ? 1 : 0;
        int allow = form.published && form.allowModel ? 1 : 0;
        LocalDateTime now = LocalDateTime.now();
        if (form.id == 0) {
            db.update("""
                INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
                VALUES(?,?,?,?,?,1,?)
                """, title, keywords, body, publish, allow, now);
        } else {
            check(db.update("""
                    UPDATE rag_document SET title=?,keywords=?,body=?,published=?,allow_model=?,updated_at=?,
                      revision=revision+1 WHERE id=? AND revision=?
                    """, title, keywords, body, publish, allow, now, form.id, form.revision) == 1,
                    "文档已更新，请刷新后再编辑");
        }
        check(db.update("""
            INSERT INTO rag_revision(document_id,revision,title,keywords,body,published,allow_model,updated_at)
            SELECT id,revision,title,keywords,body,published,allow_model,updated_at
            FROM rag_document WHERE title=? AND revision=?
            """, title, form.revision + 1) == 1, "文档版本未能归档，请重试");
        identities.log(a.signature(), (form.published ? "发布" : "下架或暂存") + "助手文档 v"
                + (form.revision+1) + (allow == 1 ? " · 允许整理 · " : " · 仅本地 · ") + title);
    }
}

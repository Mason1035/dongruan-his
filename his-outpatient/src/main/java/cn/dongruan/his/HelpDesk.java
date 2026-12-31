package cn.dongruan.his;

import org.springframework.stereotype.Service;
import java.util.*;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Pattern;
import cn.dongruan.his.common.ScheduleMapper;
import cn.dongruan.his.common.Domain.Actor;
import cn.dongruan.his.common.Domain.Doctor;
import static cn.dongruan.his.common.Domain.Role.*;

/** Local service retrieval plus separate, per-question consent for general health education. */
@Service
public class HelpDesk {
    record Article(String title, String keywords, String body) {}
    record Tracked(@com.fasterxml.jackson.annotation.JsonUnwrapped Reply result, String feedbackTicket) {}
    public record Reply(String answer, List<String> sources, String mode, String destination, LocalDate day,
            List<AppointmentService.Availability> slots, List<RagSearch.Reference> references) {
        Reply(String answer, List<String> sources, String mode, String destination, LocalDate day,
              List<AppointmentService.Availability> slots) {
            this(answer, sources, mode, destination, day, slots, List.of());
        }
        Reply(String answer, List<String> sources, String mode) {
            this(answer, sources, mode, null, null, List.of());
        }
    }

    @org.springframework.beans.factory.annotation.Autowired private AppointmentService appointments;
    private final ScheduleMapper schedules;
    @org.springframework.beans.factory.annotation.Autowired private cn.dongruan.his.common.ServiceMapper catalog;
    private static final Pattern DATE =
            Pattern.compile("(?:(20[0-9]{2})[-/年])?([0-9]{1,2})[-/月]([0-9]{1,2})日?");
    private static final Pattern WEEKDAY = Pattern.compile("(?:星期|周)([一二三四五六日天])");
    private final ManualWriter writer;
    @org.springframework.beans.factory.annotation.Autowired private AssistantSignals signals;
    @org.springframework.beans.factory.annotation.Autowired private ClinicPolicy policy;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate db;
    private final List<Article> articles = List.of(
            new Article("退费与退药", "退费 退药 退款 退回 已缴费 未执行 未检查",
                    "已付款且未执行的项目，收费员可在「挂号收费」的「可退费」列表办理退费。已完成的医技项目不能直"
                            + "接退费。已发药需由药房在「已发药」中办理退药，同时按原模拟渠道退款并恢复库存。可在"
                            + "「费用明"
                            + "细」核对原收款单。"),
            new Article("取消挂号", "退号 取消挂号 取消预约 取消就诊 退挂号 取消排队",
                    "打开患者首页，核对就诊人和日期后，在对应预约点「退号」。当日及未来预约在接诊前可退，挂号费按"
                            + "原模拟渠道退回。已过就诊日请到一楼挂号窗口核对。"),
            new Article("改约时间", "改约 改期 改时间 修改时间 改签 换时间 改预约 改日期 换医生",
                    "未报到时在患者首页点「改约时间」，可换时段或同科医生。原号保留到改约成功。新号较贵时补缴差价，较便宜时按原模拟渠道退差价，请同步更新日历。"),
            new Article("临时停诊", "临时停诊 停诊 替诊 医生请假 转约 停诊退款",
                    "如预约医生临时停诊，请打开患者首页核对受影响的预约。可以改约同科其他医生、另选日期或全额退号。已经接诊的请联系诊室。停诊未恢复且就诊日结束仍未接诊的预约将自动退号退款。"),
            new Article("候补排队", "候补 候补排队 排候补 候补超时 放号 没抢到",
                    "先选医生和日期，点已满的分时号加入候补，不收取费用。有号后按排队顺序通知，以候补通知里的截止时间为准，最晚到时段开始。请在患者首页核对就诊人并及时缴费，逾期将顺延给下一位。"),
            new Article("到院报到", "报到 签到 迟到 早到 取号 到院 挂完号 挂号以后 挂号后 看病流程",
                    "到院后，在首页核对就诊凭证，点「我已到院，报到」。分时号从开始前 30 分钟开放，结束后 30 分钟关闭。"
                            + "请按首页显示的报到时段办理，逾时请去一楼挂号窗口。已显示候诊时无需重复报到。"),
            new Article("是否需要再次挂号", "是否需要再次挂号",
                    "请先核对首页的就诊状态。过号已重排时等原诊室再叫号。仍在诊且所需报告都已出齐时，带原凭证回原诊室。"
                            + "这两种情况都不用重新挂号。已结诊、已退号或已过就诊日，请向诊台确认是否要另约。"),
            new Article("家人代办", "代办 家人 家属 父母 老人 孩子 代挂 代约 切换就诊人 授权码",
                    "让家人在患者端「我的」生成本人授权码，再用你的账号在「我的」输入该码。授权码 5 "
                            + "分钟内有效，只能用一次。挂号前核对就诊人。授权人可随时撤销。没有手机可到一楼窗口办"
                              + "理。"),
            new Article("挂号与预约", "预约 挂号 建档 号源 满号 挂个号 复诊 持卡 建卡",
                    "患者可先查号源，登录或自助建卡后继续。选好就诊人、医生、日期和时段，模拟付款成功后才占号。可"
                            + "约今天起七天。复诊可用原卡，无需重复建卡。一楼挂号窗口也可办理。"),
            new Article("候诊与叫号", "叫号 候诊 排队 过号 几号 等候 诊室",
                    "报到后在患者首页查看前方人数、候诊号和诊室，请留意叫号。医生确认过号后，同一号码会排到本诊室"
                            + "队尾，无需再挂号。疑问请联系诊台。"),
            new Article("缴费与收款", "缴费 交费 付款 支付 收费 结算 待缴 金额 合并缴费 一起付 一起交",
                    "患者首页或「门诊缴费」可逐项缴费，也可勾选同一次就诊的多个项目合并支付。患者可选模拟微信、支"
                            + "付宝，窗口还可选模拟现金。不会真实扣款。"),
            new Article("模拟支付与查单",
                    "模拟支付 支付单 扫码 二维码 模拟付款 收银台 支付失败 支付记录 查单 对账 超时",
                    "支付单 5 "
                            + "分钟有效。本机演示可打开独立模拟付款页或点击「模拟付款成功」。失败、超时或取消均不"
                            + "计入收入"
                            + "。若状态不明，先点「查询」或请收费员查「支付记录」，核对后再支付。"),
            new Article("收费日结", "日结 核对现金 现金差额 日结单 实点现金 账实相符",
                    "收费员先切换到收退款发生日，进入「挂号收费 → 收支流水 → "
                            + "日结核对」。汇总包含全部渠道。填写扣除备用金后的窗口现金净额，核对差额后可打印或导"
                            + "出。日结"
                            + "不封账。"),
            new Article("报告与医技", "看检查报告 查看报告 查报告 看报告 报告 结果 检查 检验 处置 医技 化验",
                    "完成缴费后，到二楼医技区相应窗口。结果发布后，可在患者端「查报告」或就诊详情的「项目与报告」中查"
                            + "看。仍在诊时，所需报告出齐后请返回原诊室，无需重新挂号。"),
            new Article("药房取药", "取药 拿药 药房 发药 药店 处方",
                    "处方缴费后请到一楼门诊药房，出示就诊凭证。药师核对后发药，患者端会更新为已发药。"),
            new Article("患者端登录", "登录 登陆 身份证号 手机号 取卡码 凭证 密码 就诊卡 查看病历 患者端",
                    "在「患者服务」输入就诊卡号、建卡时登记的身份证号或已绑定的手机号，任选一种，使用同一个就诊卡密码登录。窗口新建卡可用八位取卡码。窗口核验码不能登录。"
                            + "教学网页在「自助建卡」填写模拟姓名、身份证号和手机号后，点建卡核验码旁的「获取模拟验证码」，再设置密码并确认建卡。已有窗口码可直接填写。找回密码需先到窗口核验。已绑号可在任意设备点「忘记密码」，用原号码和窗口签发的 8 位重置核验码设密，核验码 5 分钟内有效。未绑定请到窗口办理。"),
            new Article("就诊导航", "楼层 导航 怎么走 导览 地图 几楼 在哪里 在哪 路线 导医 怎么去",
                    "一楼设挂号收费、候诊厅和药房，二楼为检查、检验与处置，三楼和四楼为医生诊室。打开「院内导览」"
                            + "选择目的地可查看具体位置。"),
            new Article("出诊排班", "排班 停诊 调整限额 限额 出诊",
                    "「出诊排班」可查询七日号源，点选余号可直接挂号。「当日号源」可核对出诊人数和限额。管理员可调"
                            + "整当天及后六天的限额，下限是已挂人数，上限为 150。调整时还需保留有效候补名额。临时停诊请使用排班中的停诊操作。"),
            new Article("药房库存", "盘点 低库存 药品库存 入库 存量 临期 预警值 预留 药品建档 药库管理 出库",
                    "在「药房管理」的「药库管理」中可建档、出入库、盘点并调整预警值。已缴费待发药的库存已预留，不"
                            + "能手动调走。过期药品不能发放。历史变动见「出入库记录」。"),
            new Article("接诊和结诊", "结诊 接诊 病历 开单 结束就诊",
                    "医生接诊后保存病历，可开检查、检验和处置申请。完成医技后核对报告，保存诊断并点击「确认诊断」"
                            + "，随后可开处方。结诊前应完成或撤销全部待办。"));

    public HelpDesk(ManualWriter writer, ScheduleMapper schedules) {
        this.schedules = schedules;
        this.writer = writer;
    }

    public boolean enabled() {
        return writer.enabled();
    }

    private LocalDate requestedDay(String question) {
        LocalDate today = LocalDate.now();
        var date = DATE.matcher(question);
        if (date.find()) {
            int year = date.group(1) == null ? today.getYear() : Integer.parseInt(date.group(1));
            LocalDate d = LocalDate.of(year, Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)));
            if (date.group(1) == null && today.getMonthValue() == 12 && d.getMonthValue() == 1)
                return d.plusYears(1);
            return d;
        }
        var weekday = WEEKDAY.matcher(question);
        if (weekday.find()) {
            int index = "一二三四五六日天".indexOf(weekday.group(1));
            DayOfWeek target = DayOfWeek.of(Math.min(7, index + 1));
            if (question.contains("下周") || question.contains("下星期"))
                return today.plusWeeks(1).with(target);
            return today.with(TemporalAdjusters.nextOrSame(target));
        }
        if (question.contains("大后天"))
            return today.plusDays(3);
        if (question.contains("后天"))
            return today.plusDays(2);
        if (question.contains("明天") || question.contains("明日"))
            return today.plusDays(1);
        if (question.matches(
                    ".*(下周|下个月|下月|下星期|昨天|前天|下个星期|周末|[0-9]+天后|[一二三四五六七八九]天后).*"))
            throw new DateTimeException("unsupported date");
        return today;
    }

    // Dynamic answers use only the public schedule. No booking is written from chat.
    private Reply directory(String question, Actor actor) {
        String s = question.replace("心内科", "心血管内科")
                           .replace("呼吸科", "呼吸内科")
                           .replace("消化科", "消化内科")
                           .replace("药店", "门诊药房");
        boolean where = s.matches(".*(哪里|在哪|位置|几层|几楼|怎么走|怎么去|导航|导览|地图|路线).*");
        boolean requestSlots = s.matches(
                ".*(有号|还有.*号|剩.*号|有.*号源|出诊|排班|能挂|有空|可挂|余号|坐诊|能约|能预约|约得到).*");
        boolean booking = s.matches(".*(挂号|预约|挂.*科|预约.*号).*");
        if (!where && !requestSlots && !booking)
            return null;
        if (s.matches(".*(报告|改约|改期|报到|签到|代办|退费|退号|退款|取消|退药|看结果|查结果|盘点|调整限额|"
                    + "怎么排班|停诊|候补|换医生|转约|过号|错过|支付失败|扣款|驳回|待取药|凭证|复核|已发药|退回).*"))
            return null;
        var current = schedules.doctors(LocalDate.now());
        List<Doctor> target =
                current.stream().filter(d -> s.contains(d.department()) || s.contains(d.name())).toList();
        String destination = target.isEmpty() ? null : target.get(0).department();
        if (where && !requestSlots) {
            if (catalog != null) {
                var service = catalog.services()
                                      .stream()
                                      .filter(item -> s.contains(item.name()))
                                      .max(Comparator.comparingInt(item -> item.name().length()));
                if (service.isPresent()) {
                    var item = service.get();
                    return new Reply(
                            item.name() + "的办理地点为 " + item.destination() + "。请核对缴费后的就诊指引。",
                            List.of("医技项目目录"), "院内导览", item.destination(), null, List.of());
                }
            }
            if (!target.isEmpty()) {
                String rooms = String.join("，", target.stream().map(d -> d.name() + " " + d.room()).toList());
                return new Reply("当前排班位置为 " + rooms + "。请以本次凭证上的诊室为准。", List.of("出诊目录"),
                        "院内导览", destination, null, List.of());
            }
            String[] desks = {"挂号收费", "候诊大厅", "门诊药房", "检查区", "检验区", "处置区"};
            String[] words = {"挂号|收费|缴费", "候诊|等候", "药房|取药|拿药", "检查|心电图|超声",
                    "检验|化验|抽血", "处置|换药"};
            for (int i = 0; i < words.length; i++) {
                if (s.matches(".*(" + words[i] + ").*")) {
                    return new Reply(
                            desks[i] + "在门诊楼 " + (i / 3 + 1) + " 层。具体办理地点请以缴费后的就诊指引为准。",
                            List.of("院内位置表"), "院内导览", desks[i], null, List.of());
                }
            }
            return null;
        }
        if (!actor.may(REG, DOCTOR, PATIENT) || (!requestSlots && target.isEmpty()))
            return null;
        LocalDate day;
        try {
            day = requestedDay(s);
        } catch (DateTimeException e) {
            return new Reply("请指定有效的日期，例如明天、周三或具体年月日。", List.of(), "日期提示");
        }
        if (day.isBefore(LocalDate.now()) || day.isAfter(LocalDate.now().plusDays(6)))
            return new Reply("当前只可查询今天起七天内的号源。", List.of("挂号与预约"), "日期提示");
        if (s.matches(".*[一-龥]科.*") && target.isEmpty() && !s.matches(".*(科室|哪些科|什么科|各科|全科室).*"))
            return new Reply("排班表中没有匹配的科室，请核对完整科室名称。", List.of("出诊排班"), "实时号源");
        var rows = appointments.onDay(day)
                           .doctors()
                           .stream()
                           .filter(d -> target.isEmpty() || target.stream().anyMatch(t -> t.id() == d.id()))
                           .toList();
        int total = rows.stream().mapToInt(AppointmentService.Availability::remaining).sum();
        String label = target.isEmpty() ? "全院" : target.size() == 1 ? target.get(0).name() : destination;
        return new Reply(day + " " + label
                        + (total == 0 ? " 暂无剩余号源，请换一天查询。"
                                      : " 剩余 " + total + " 个号源，以模拟付款成功为准。"),
                List.of("出诊排班"), "实时号源", destination, day, rows);
    }

    public Reply answer(String q, Actor actor) {
        return answer(q, actor, true);
    }

    public Reply answer(String q, Actor actor, boolean useModel) {
        return answer(q, actor, useModel, false, new ManualWriter.Attempt());
    }

    Tracked tracked(String question, Access.Session session, boolean useModel, boolean healthConsent) {
        long since = System.nanoTime();
        var attempt = new ManualWriter.Attempt();
        var reply = answer(question, session.actor(), useModel, healthConsent, attempt);
        return new Tracked(reply, signals.register(session, question, reply, since, attempt));
    }

    Reply answer(String q, Actor actor, boolean useModel, boolean healthConsent, ManualWriter.Attempt attempt) {
        String s = java.text.Normalizer.normalize(q, java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\s\\p{Cf}]+", "").replace("报道", "报到").replace("侯诊", "候诊");
        String safety = s.replaceAll("[\\p{P}\\p{S}]+", "");
        if (HealthQuestions.emergency(safety))
            return new Reply("若有紧急情况，请立即拨打 120 或前往急诊。不要等待线上答复。",
                    List.of("紧急就医提示"), "急诊提示");
        if (HealthQuestions.restricted(safety))
            return new Reply("可以咨询一般健康知识。具体诊断、报告解读和用药请咨询接诊医生或药师。不能代查他人资料。",
                    List.of(), "范围提示");
        if (schedules != null && s.matches(".*(挂哪|什么科|哪个科|导诊|看哪).*")) {
            List<String> departments = new ArrayList<>();
            if (s.matches(".*(儿童|宝宝|小孩|孩子|婴儿|儿科).*")) {
                departments.add("儿科");
            } else {
                for (var rule : List.of(List.of("咳嗽|咽喉|呼吸", "呼吸内科"), List.of("胃|消化|腹胀", "消化内科"),
                             List.of("眼|视力", "眼科"), List.of("普外科|外科复诊|术后复诊", "普外科"),
                             List.of("心血管|心内科|心脏复诊", "心血管内科"))) {
                    if (s.matches(".*(" + rule.get(0) + ").*")) departments.add(rule.get(1));
                }
            }
            if (departments.size() == 1) {
                String department = departments.get(0);
                LocalDate day = LocalDate.now();
                for (int i = 0; i < 7; i++) {
                    var slots = appointments.onDay(day.plusDays(i)).doctors().stream()
                                    .filter(d -> d.department().equals(department)).toList();
                    if (slots.stream().anyMatch(d -> d.remaining() > 0) || (i == 6 && !slots.isEmpty()))
                        return new Reply("可先向" + department + "分诊台咨询。下方是" + day.plusDays(i)
                                        + "的排班。仅作科室指引，具体请以医务人员分诊为准。",
                                List.of("门诊科室目录"), "智能导诊", department, day.plusDays(i), slots);
                }
            }
            return new Reply("没有匹配到唯一的在院科室，请向一楼导诊台咨询。若情况紧急请及时求助急诊。",
                    List.of("门诊科室目录"), "分诊咨询");
        }
        Reply live = schedules == null ? null : directory(s, actor);
        if (live != null)
            return live;
        // A bare repeat-booking question is ambiguous. Never outrank a specific cause
        // such as a skipped call, a rejected prescription or a partial report.
        if (safety.matches("(请问|请问一下)?(我|现在|今天|这种情况|那我){0,2}(是否|是不是)?还?"
                + "(要不要|需不需要|用不用|需要|用|要|得|应该)?(重|重新|再|再次)挂(一次|个|一下)?号?(吗|么|嘛|呢|啊)?"))
            s = "是否需要再次挂号";
        // Health questions never fall through to the manual summarizer. A new patient can ask
        // without an encounter. Unknown terms can also be sent via the explicit one-turn action.
        if (!HealthQuestions.service(safety) && (HealthQuestions.topic(safety) || healthConsent)) {
            if (actor.role() != PATIENT) return fromKnowledge(s, false, attempt);
            String question = java.text.Normalizer.normalize(q, java.text.Normalizer.Form.NFKC)
                    .replaceAll("[\\s\\p{Cf}]+"," ").strip();
            if (HealthQuestions.privateInput(question, actor))
                return new Reply("请去掉姓名、证件号、联系方式等个人信息，只描述不适和持续时间。问题未发送至模型。",
                        List.of(), "健康问答隐私提示");
            return health(question, s, healthConsent, attempt);
        }
        return fromKnowledge(s, useModel, attempt);
    }

    private Reply health(String question, String query, boolean consent, ManualWriter.Attempt attempt) {
        var profile = writer.profile();
        var index = index();
        var hits = index.retrieve(query, profile.topK()).stream()
                .filter(h -> !"服务手册".equals(h.document().kind()))
                .filter(h -> !HealthQuestions.service(h.document().title())
                        || query.contains(h.document().title())).toList();
        if (!hits.isEmpty()) {
            return new Reply(hits.get(0).text() + " 仅供健康科普，不能替代医生面诊。",
                    hits.stream().map(h -> h.document().title()).toList(), "健康科普 · 院内知识库",
                    null, null, List.of(), hits.stream().map(RagSearch.Passage::citation).toList());
        }
        if (!profile.enabled()) return new Reply("院内暂无相关资料，健康问答暂未开启。持续或加重的不适请及时就医。",
                List.of(), "健康问答未开启");
        if (!consent) return new Reply("院内暂无相关资料。可以请 DeepSeek 解释常见原因、观察要点和就医时机。"
                + "确认后仅发送上面这条问题，不附带账户、病历或聊天记录。请先确认问题里没有个人信息。",
                List.of(), "健康问答确认");
        var result = writer.health(profile, question, attempt);
        var current = writer.profile();
        if (result.isEmpty() || !current.enabled() || current.revision() != profile.revision())
            return new Reply("暂时无法提供可靠的健康解答。请稍后再试，症状持续或加重请及时就医，紧急情况拨打 120。",
                    List.of(), "健康问答暂不可用");
        return new Reply(result.get() + "\n\n仅供健康科普，不能替代医生面诊。",
                List.of(), "DeepSeek · 健康科普");
    }

    private volatile RagSearch cached;

    int manualCount() { return articles.size(); }

    RagSearch index() {
        List<RagSearch.Document> docs = new ArrayList<>();
        if (db != null) {
            docs.addAll(db.query("""
                    SELECT id,title,keywords,body,revision,allow_model FROM rag_document
                    WHERE published=1 ORDER BY updated_at DESC,id DESC
                    """, (r,n) -> new RagSearch.Document("服务文档", r.getLong(1), r.getInt(5),
                            r.getString(2), r.getString(3), r.getString(4), r.getBoolean(6))));
            // Original short articles maintained by operations remain local, regardless of model settings.
            docs.addAll(db.query("SELECT id,title,keywords,body FROM service_guide WHERE enabled=1 ORDER BY id DESC",
                    (r,n) -> new RagSearch.Document("院内知识库", r.getLong(1), 0,
                            r.getString(2), r.getString(3), r.getString(4), false)));
        }
        for (Article entry : articles) {
            docs.add(new RagSearch.Document("服务手册", 0, 0, entry.title, entry.keywords, entry.body, true));
        }
        RagSearch active = cached;
        if (active == null || !active.matches(docs)) {
            active = new RagSearch(docs);
            cached = active;
        }
        return active;
    }

    private Reply fromKnowledge(String query, boolean useModel, ManualWriter.Attempt attempt) {
        var profile = writer.profile();
        RagSearch index = index();
        var hits = index.retrieve(query, profile.topK());
        if (hits.isEmpty())
            return new Reply("服务手册暂无匹配条目。可以询问挂号、退费、候诊、取药和报告查询，或联系服务台。",
                    List.of(), HealthQuestions.service(query.replaceAll("[\\p{P}\\p{S}]+", ""))
                            ? "院内服务未命中" : "知识库未命中");
        var first = hits.get(0);
        String mode = "服务手册".equals(first.document().kind()) ? "本地知识库" : "院内知识库";
        String answer = first.text();
        if (useModel && profile.enabled() && first.document().allowModel()) {
            var approved = hits.stream().filter(h -> h.document().allowModel()).toList();
            var result = writer.write(profile, approved.stream().map(RagSearch.Passage::article).toList(), attempt);
            // A publication or settings change during inference invalidates the in-flight answer.
            if (profile.revision() != writer.profile().revision() || index != index())
                return fromKnowledge(query, false, attempt);
            if (result.isPresent()) {
                hits = approved;
                answer = result.get();
                mode = "DeepSeek · 服务手册";
            } else {
                mode = "本地检索 · 模型暂不可用";
            }
        }
        // A newly released offer can have a different limit from an earlier offer on the same card.
        // Resolve the current limit after retrieval so it is never cached or sent to a model.
        if (policy != null && Set.of("候补有号后的操作", "候补排队").contains(first.document().title())) {
            answer = "当前新发放的候补名额最多保留 " + policy.holdMinutes()
                    + " 分钟。已收到名额请以自己的付款倒计时为准。" + answer;
        }
        return new Reply(answer, hits.stream().map(h -> h.document().title()).toList(), mode, null, null,
                List.of(), hits.stream().map(RagSearch.Passage::citation).toList());
    }
}

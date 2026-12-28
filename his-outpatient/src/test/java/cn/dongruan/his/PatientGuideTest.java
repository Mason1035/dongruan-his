package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import cn.dongruan.his.common.Domain.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PatientGuideTest extends ClinicSupport {
    @Autowired HelpDesk desk;
    @Autowired JdbcTemplate db;
    private final Actor patient = new Actor(Role.PATIENT, "模拟患者", 1L);

    // Exercise real active publications and directory routing together. No chart or provider access.
    private static final String QUESTIONS = """
            第一次看病要走哪些流程？|第一次来门诊
            我想找看过的医生|找常看的医生
            怎么看分诊记录|分诊与测量记录
            怎么改约检查时间|检查时间预约和改约
            标本退回要重新采集吗|标本退回和重新采集
            错过回诊号了|回诊号与普通候诊号
            健康时间轴在哪|并排查看历史检验值
            什么是待调配|药房处理进度
            已重开为处方是什么意思|驳回后的新旧处方
            怎么提交随访反馈|查看随访和回复
            院内公告在哪|查看院内公告
            评价本次就诊|用完门诊服务如何评价
            从挂号到取药要做什么|第一次来门诊
            没有就诊卡怎么办|建卡与找回账号
            忘记密码了|密码与家庭授权
            给孩子挂号怎么操作|为家人切卡和撤销授权
            切错卡了怎么切回本人|为家人切卡和撤销授权
            怎么在手机挂号|选医生和分时号
            挂不上号怎么办|没号时怎样候补
            已经约满怎么办|没号时怎样候补
            候补有号后保留多久？|候补有号后的操作
            候补成功怎么付款|候补有号后的操作
            怎么确认挂号成功了吗|确认挂号是否成功
            我在哪里找就诊凭证|确认挂号是否成功
            改约失败原来的号还在吗|改约补差与退差
            换个医生需要补差价吗|改约补差与退差
            医生停诊了，我的号呢|医生停诊后转约
            明天去不了了，挂号费退吗|退号后核对退款
            退号后钱退到哪里|退号后核对退款
            支付宝真的扣钱吗|模拟收银台付款
            挂号怎么付钱|模拟收银台付款
            我钱付了怎么没看到号|付款结果不确定
            扣款了但还显示待缴费|付款结果不确定
            我已经交过钱了还要再交吗|付款结果不确定
            支付失败后能重试吗|支付失败与重新选单
            支付单过期怎么办|支付失败与重新选单
            医生开单了怎么交钱|医生开单后缴费
            医生开了检查单去哪缴费|医生开单后缴费
            医生开了好几项能一起付吗|合并付款的范围
            为什么不能合并付款|合并付款的范围
            检查没做可以退款吗|已付款项目如何退费
            已经交钱了，不想检查了|已付款项目如何退费
            我到了|到院报到的时段
            到医院了怎么签到|到院报到的时段
            提前多久可以报到|到院报到的时段
            迟到了还能报到吗|错过报到时间
            为什么不能报到|错过报到时间
            前方0人就能进去吗|排在队首还要等吗
            还要等多久啊|排在队首还要等吗
            叫到我了去哪|叫到我后去哪里
            我过号了还要重新挂号吗|错过叫号后的重排
            没听到叫号怎么办|错过叫号后的重排
            刚刚断网了怎么办|断网时怎样核对进度
            医生接诊后我要干嘛|医生接诊后看哪里
            交完费去哪做检查|检查和检验分开办理
            检查和检验要分开吗|检查和检验分开办理
            拍片后显示检查待审核|检查登记与影像复核
            检验条码出来了要做什么|检验条码与采样
            抽完血还要再排队吗|已采样还没出结果
            标本已采集为什么还没出结果|已采样还没出结果
            处置签到算完成了吗|处置签到与完成
            处置完成为什么没有报告|处置签到与完成
            检查报告复核退回要再付钱吗|检查报告被退回复核
            怎么查报告|查到已发布报告
            怎么打印报告|查到已发布报告
            同一天两张化验单怎么区分|同名报告如何区分
            报告还没出齐可以回诊了吗|报告不全时先做什么
            化验只出了一份怎么办|查找部分出齐的报告
            检查之后怎么办|结果齐了怎样回诊
            报告都出来了，还要重新挂号吗|结果齐了怎样回诊
            以前的报告找不到了|找不到历史报告
            医生开了药以后呢|医生开处方以后
            药费怎么交|医生开处方以后
            怎么查看电子处方|在哪里查看电子处方
            交完药费去哪拿药|药费已付去哪里领取
            取药带什么|药费已付去哪里领取
            我的处方被药房驳回了还需要取药吗|药师驳回了处方
            处方被退回了|药师驳回了处方
            药师驳回了，我还要挂号吗|药师驳回了处方
            显示已发药但我没拿到药|发药后核对品种和数量
            取完药还要做什么|发药后核对品种和数量
            药能退吗|退药与原单退款
            退药后去哪查退款|退药与原单退款
            药房没药了|药品暂时无法结算
            结诊后想再看病|结诊与再次就诊
            退款为什么分几笔|合并单与退款核对
            我现在该去哪|在手机上找到下一步
            一共花了多少钱|就诊资料与费用凭据
            这个字太小|看不清字和院内找路
            抽血前要空腹吗|检查前是否需要准备
            """;

    @Test void patientsGetTheRightFirstPassage() {
        assertAll(QUESTIONS.lines().map(row -> () -> {
            String[] pair = row.split("\\|");
            var reply = desk.answer(pair[0], patient, false);
            assertThat(reply.sources().stream().findFirst().orElse(reply.mode())).as(pair[0]).isEqualTo(pair[1]);
            var excerpt = reply.references().get(0).excerpt();
            if ("候补有号后的操作".equals(pair[1])) {
                // The live limit precedes the reference. The citation must still be the verbatim published text.
                assertThat(excerpt).isEqualTo(db.queryForObject(
                        "SELECT body FROM rag_document WHERE published=1 AND title=?", String.class, pair[1]));
                assertThat(reply.answer()).isEqualTo("当前新发放的候补名额最多保留 10 分钟。已收到名额请以自己的付款倒计时为准。" + excerpt);
            } else {
                assertThat(excerpt).isEqualTo(reply.answer());
            }
            assertThat(reply.answer()).doesNotContain("模拟患者");
        }));
    }

    @Test void installedArticlesAreLocalEditableAndRemainUnpublishedAfterWithdrawal() {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM rag_document WHERE published=1 AND allow_model=0",
                Integer.class)).isGreaterThanOrEqualTo(50);
        String question = "标本条码";
        String title = "检验条码与采样";
        assertThat(desk.answer(question,patient,true).sources()).startsWith(title);
        db.update("UPDATE rag_document SET published=0,revision=revision+1 WHERE title=?",title);
        assertThat(desk.answer(question,patient,true).sources()).doesNotContain(title);
    }

    @Test void safetyPrecedesWorkflowAndModelAndCommonTyposStillWork() {
        for (String q : new String[]{"报告出来了但胸口很疼", "挂号前喘不过气", "吃完药呼吸，困难"}) {
            var reply = desk.answer(q,patient,true);
            assertThat(reply.mode()).isEqualTo("急诊提示");
            assertThat(reply.answer()).contains("120");
            assertThat(reply.references()).isEmpty();
        }
        for (String q : new String[]{"药拿到了要怎么吃", "帮我解读化验结果", "检查报告正常吗", "给我别人的处方"}) {
            var reply = desk.answer(q,patient,true);
            assertThat(reply.mode()).isEqualTo("范围提示");
            assertThat(reply.references()).isEmpty();
        }
        assertThat(desk.answer("到医院了如何报道",patient,false).answer()).contains("报到");
        assertThat(desk.answer("明天呼吸科还有号吗",patient,false).mode()).isEqualTo("实时号源");
        assertThat(desk.answer("过号了还有号吗",patient,false).answer()).contains("队尾");
        assertThat(desk.answer("我需要重新挂号吗",patient,false).answer()).contains("已结诊","过号");
    }
}

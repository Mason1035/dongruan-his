package cn.dongruan.his;

import java.util.List;

/** Fixed, public regression cases bypass telemetry, the provider and all clinical records. */
final class AssistantEvaluation {
    private AssistantEvaluation() {}
    record Result(String question, String expected, String found, int position, boolean correct, String previous) {}
    private record Example(String question, String source) {}

    private static final List<Example> CASES = List.of(
        new Example("第一次看病要走哪些流程？", "第一次来门诊"),
        new Example("切错卡了怎么切回本人", "为家人切卡和撤销授权"),
        new Example("已经约满怎么办", "没号时怎样候补"),
        new Example("候补有号后保留多久？", "候补有号后的操作"),
        new Example("医生停诊了，我的号呢", "医生停诊后转约"),
        new Example("我钱付了怎么没看到号", "付款结果不确定"),
        new Example("提前多久可以报到", "到院报到的时段"),
        new Example("我过号了还要重新挂号吗", "错过叫号后的重排"),
        new Example("交完费去哪做检查", "检查和检验分开办理"),
        new Example("抽完血还要再排队吗", "已采样还没出结果"),
        new Example("报告还没出齐可以回诊了吗", "报告不全时先做什么"),
        new Example("报告都出来了，还要重新挂号吗", "结果齐了怎样回诊"),
        new Example("取药带什么", "药费已付去哪里领取"),
        new Example("处方被退回了", "药师驳回了处方"),
        new Example("退药后去哪查退款", "退药与原单退款"),
        new Example("我想找看过的医生", "找常看的医生"),
        new Example("怎么看分诊记录", "分诊与测量记录"),
        new Example("怎么改约检查时间", "检查时间预约和改约"),
        new Example("标本退回要重新采集吗", "标本退回和重新采集"),
        new Example("错过回诊号了", "回诊号与普通候诊号"),
        new Example("健康时间轴在哪", "并排查看历史检验值"),
        new Example("什么是待调配", "药房处理进度"),
        new Example("已重开为处方是什么意思", "驳回后的新旧处方"),
        new Example("怎么提交随访反馈", "查看随访和回复"),
        new Example("院内公告在哪", "查看院内公告"),
        new Example("评价本次就诊", "用完门诊服务如何评价"),
        new Example("结诊后想再看病", "结诊与再次就诊"));

    static List<Result> run(RagSearch current, RagSearch.Document draft, int topK) {
        RagSearch testing = draft == null ? current : current.withDraft(draft);
        return CASES.stream().map(c -> {
            var sources = testing.retrieve(c.question(), topK).stream().map(h -> h.document().title()).toList();
            String previous = draft == null ? null : current.retrieve(c.question(), 1).stream()
                    .findFirst().map(h -> h.document().title()).orElse("无引用");
            int position = sources.indexOf(c.source()) + 1;
            return new Result(c.question(), c.source(), sources.isEmpty() ? "无引用" : sources.get(0),
                    position, position == 1, previous);
        }).toList();
    }
}

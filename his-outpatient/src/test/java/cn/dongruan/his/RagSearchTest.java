package cn.dongruan.his;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import org.junit.jupiter.api.Test;

class RagSearchTest {
    private final RagSearch.Document a = new RagSearch.Document("服务文档",3,4,"行李寄存","存包 寄存箱",
            "短时开放。\n候诊大厅设有自助寄存柜。",false);

    @Test void lexicalSearchMatchesBodyAndReturnsExactlyOnePassagePerDocument() {
        var engine = new RagSearch(List.of(a));
        var matches = engine.retrieve("自助寄存柜",3);
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).section()).isEqualTo(2);
        assertThat(matches.get(0).citation().revision()).isEqualTo(4);
        assertThat(engine.retrieve("寄存箱",1)).isNotEmpty();
        assertThat(engine.retrieve("如何知道实时天气",5)).isEmpty();
        assertThat(engine.matches(List.of())).isFalse();
    }

    @Test void deduplicatesAndCapsResults() {
        var b = new RagSearch.Document("院内知识库",4,0,"行李托管","存包","到服务台核对。",false);
        var engine = new RagSearch(List.of(a,a,b));
        assertThat(engine.retrieve("存包",1)).hasSize(1);
        assertThat(engine.retrieve("存包",5)).hasSize(2);
    }

    @Test void segmentsLongDocumentsWithoutDroppingText() {
        String text = "服".repeat(319)+"🌱"+"条".repeat(400);
        assertThat(RagSearch.split(text)).allMatch(t -> t.length() <= 320);
        assertThat(String.join("",RagSearch.split(text))).isEqualTo(text);
    }

    @Test void rareTitleRepeatedInContentFindsTheAnswerBeyondTheIntroduction() {
        var docs = new java.util.ArrayList<RagSearch.Document>();
        for (int i=0; i<60; i++) docs.add(new RagSearch.Document("服务文档",i,1,"流程"+i,
                "缴费","到一楼窗口凭号码查询本次就诊的已付项目与费用明细。",false));
        String key = "教学青梧寄存处";
        docs.add(new RagSearch.Document("服务文档",80,3,key,key,
                "仅供演示。\n教学青梧寄存处位于西门，凭证领取。",false));
        var matches = new RagSearch(docs).retrieve(key,3);
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).section()).isEqualTo(2);
        assertThat(matches.get(0).text()).contains("西门");
    }
}

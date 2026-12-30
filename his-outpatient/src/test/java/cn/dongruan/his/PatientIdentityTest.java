package cn.dongruan.his;

import static org.assertj.core.api.Assertions.*;
import cn.dongruan.his.common.Domain.Fault;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PatientIdentityTest extends ClinicSupport {
    @Autowired JdbcTemplate db;

    private Map<String,Object> signupBody(String id) {
        var data = new HashMap<String,Object>(Map.of("name","模拟新卡","gender","女","age",26,
                "password","Demo-test-0202","confirmed",true));
        if (id != null) data.put("idNumber",id);
        return data;
    }

    @Test void dateRegionSequenceAndCheckDigitAreVerifiedIndependently() {
        LocalDate date = LocalDate.of(2026,12,28);
        String prefix = "51999920000229";
        assertThatThrownBy(() -> PatientIdentity.cardName("虚构" + prefix + "001X"))
            .isInstanceOf(Fault.class).hasMessageContaining("姓名");
        var lower = java.util.stream.IntStream.range(1,80).mapToObj(i -> checkedId(prefix+String.format("%03d", i*2)))
            .filter(s -> s.endsWith("X")).findFirst().orElseThrow();
        assertThat(PatientIdentity.validate(lower.toLowerCase(Locale.ROOT),26,"女",date)).isEqualTo(lower);
        for (String bad : List.of("", "123456789012345", lower.substring(0,17)+"0",
                checkedId(prefix+"000"),checkedId("99999920000229002"),checkedId("51010020000229002"),
                checkedId("51999920010229002"), checkedId("51999920270101002"),checkedId("51999918010101002")))
            assertThatThrownBy(()->PatientIdentity.validate(bad,26,"女",date)).isInstanceOf(Fault.class);
        assertThatThrownBy(()->PatientIdentity.validate(lower,25,"女",date)).isInstanceOf(Fault.class);
        assertThatThrownBy(()->PatientIdentity.validate(lower,26,"男",date)).isInstanceOf(Fault.class);
        assertThatThrownBy(()->new PatientIdentity(db,"","jdbc:mysql://localhost/unused")
            .fingerprint(testIdentity(26,"女"),26,"女")).isInstanceOf(Fault.class).hasMessageContaining("保护");
    }

    @Test void onlyOneCardAndNoIdentifierInResponses() throws Exception {
        String id = testIdentity(26,"女");
        expect("", "POST", "/account/register", signupBody(null),400);
        expect("", "POST", "/account/register", signupBody(id.substring(0,17)+"!"),400);
        var created = registerPatient(signupBody(id));
        long card = created.get("card").asLong();
        String digest=db.queryForObject("SELECT identity_digest FROM patient_identity WHERE card_id=?",String.class,card);
        assertThat(digest).matches("[0-9a-f]{64}").doesNotContain(id);
        assertThat(created.toString()).doesNotContain(id,digest,"idNumber");
        var auth = post("", "/login", Map.of("account",String.valueOf(card),"password","Demo-test-0202"));
        assertThat(get(auth.path("token").asText(),"/board").toString()).doesNotContain(id,digest,"idNumber");
        expect("", "POST", "/account/register", signupBody(id),403);
        expect("", "POST", "/account/register", verifiedRegistration(signupBody(id)),409);
        var draft = new HashMap<>(registration(1,today));
        draft.put("idNumber",id);
        String reg=role("REG");
        expect(reg,"POST","/payments",signup(draft),409);
        draft.remove("idNumber");
        expect(reg,"POST","/payments",signup(draft),400);
    }

    @Test void aCardCreatedWhileTheWindowIsCollectingCannotBeBilledTwice() throws Exception {
        var reg=role("REG");
        var draft=registration(2,today.plusDays(2));
        String number=draft.get("idNumber").toString();
        var payment=checkout(reg,signup(draft));
        var change=new HashMap<>(draft);
        change.put("idNumber",testIdentity(26,"女"));
        expect(reg,"POST","/payments",signup(change),409);
        registerPatient(signupBody(number));
        var settled=post(reg,payment+"/simulate",Map.of("result","SUCCESS"));
        assertThat(settled.at("/trade/payState").asText()).isEqualTo("FAILED");
        assertThat(settled.toString()).doesNotContain(number);
    }

    @Test void concurrentSignUpsAreUnique() throws Exception {
        String number = testIdentity(26,"女");
        var verified = verifiedRegistration(signupBody(number));
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<Integer> create = () -> {
            barrier.await(10,java.util.concurrent.TimeUnit.SECONDS);
            return run("", "POST", "/account/register", verified).getResponse().getStatus();
        };
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(create);var b=pool.submit(create);
            assertThat(List.of(a.get(),b.get())).containsExactlyInAnyOrder(200,403);
        } finally { pool.shutdownNow(); }
    }
}

package cn.dongruan.his;

import static cn.dongruan.his.common.Domain.*;
import static cn.dongruan.his.common.Domain.Role.DOCTOR;
import cn.dongruan.his.common.ClinicalMapper;
import cn.dongruan.his.common.ClinicalMapper.Favorite;
import cn.dongruan.his.drugstore.DrugMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PrescriptionGroups {
    private final ClinicalMapper groups;
    private final DrugMapper drugs;
    private final ObjectMapper json;

    PrescriptionGroups(ClinicalMapper groups, DrugMapper drugs, ObjectMapper json) {
        this.groups = groups;
        this.drugs = drugs;
        this.json = json;
    }

    public record Line(int itemId, int quantity, String instruction, Usage usage) {}
    public record Group(Long id, String title, List<Line> lines, int revision) {}
    public record Selection(long id, int revision, int noteRevision, String requestKey, boolean reviewed, boolean duplicateReviewed, Map<Integer,Integer> expectedPrices) {}
    private static final String CHANGED = "组合已更改或删除，请刷新后重新核对";

    private Group decode(Favorite f) {
        try {
            List<Line> lines = json.readValue(f.payload(), new TypeReference<>() {});
            return new Group(f.id(), f.title(), lines, f.revision());
        } catch (JsonProcessingException e) {
            throw new Fault(500, "组合数据异常，请联系管理员");
        }
    }

    @Transactional(readOnly = true)
    public List<Group> list(Actor a) {
        a.require(DOCTOR);
        return groups.favorites(a.account()).stream().map(this::decode).toList();
    }

    private List<Line> normalize(List<Line> input) {
        check(input != null && input.size() >= 2 && input.size() <= 8, "每组请选择 2 至 8 种药品");
        Set<Integer> used = new HashSet<>();
        List<Line> result = new ArrayList<>();
        for (Line line : input) {
            check(line != null && line.itemId() > 0, "请逐项选择药品");
            check(used.add(line.itemId()), "同一组合中药品不能重复");
            check(line.quantity() > 0 && line.quantity() <= 20, "每种药品数量应为 1 至 20");
            check(line.usage() != null, "请逐项填写用法用量");
            result.add(new Line(line.itemId(), line.quantity(), clean(line.instruction(), 160, "备注"),
                    VisitService.validateUsage(line.usage())));
        }
        return result;
    }

    @Transactional
    public void save(Actor a, Group input) {
        a.require(DOCTOR);
        String title = required(input.title(), 48, "组合名称");
        List<Line> lines = normalize(input.lines());
        var catalog = drugs.list().stream().map(DrugMapper.Drug::id).collect(Collectors.toSet());
        check(lines.stream().allMatch(l -> catalog.contains(l.itemId())), "请从药品目录重新选择");
        String payload;
        try {
            payload = json.writeValueAsString(lines);
        } catch (JsonProcessingException e) {
            throw new Fault(400, "请核对组合格式");
        }
        if (input.id() == null) {
            check(input.revision() == 0, CHANGED);
            groups.addFavorite(a.account(), title, payload, LocalDateTime.now());
        } else {
            check(input.revision() > 0 && input.revision() < Integer.MAX_VALUE
                            && groups.updateFavorite(a.account(), input.id(), input.revision(),
                                    title, payload, LocalDateTime.now()) == 1, CHANGED);
        }
    }

    @Transactional
    public void remove(Actor a, long id, int revision) {
        a.require(DOCTOR);
        check(groups.deleteFavorite(a.account(), id, revision) == 1, CHANGED);
    }

    // Lock the selected revision inside the issuing transaction. Drug locks follow the payment order.
    List<Line> selected(Actor a, Selection s) {
        a.require(DOCTOR);
        check(s.reviewed(), "请核对每项药品、数量和用法用量");
        Favorite group = groups.lockFavorite(a.account(), s.id());
        check(group != null && group.revision() == s.revision(), CHANGED);
        return normalize(decode(group).lines()).stream().sorted(Comparator.comparingInt(Line::itemId)).toList();
    }
}

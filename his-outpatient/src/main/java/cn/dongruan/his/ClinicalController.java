package cn.dongruan.his;

import cn.dongruan.his.common.ClinicalMapper.Draft;
import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ClinicalController {
    private final Access access;
    private final HttpServletRequest request;
    private final VisitService visits;
    private final VisitDrafts drafts;
    private final PrescriptionGroups groups;
    private final ClinicalWorkflow workflow;
    private final ExamResources resources;

    ClinicalController(Access access, HttpServletRequest request, VisitService visits,
            VisitDrafts drafts, PrescriptionGroups groups, ClinicalWorkflow workflow, ExamResources resources) {
        this.resources = resources;
        this.access = access;
        this.request = request;
        this.visits = visits;
        this.drafts = drafts;
        this.groups = groups;
        this.workflow = workflow;
    }

    @GetMapping("/clinical/devices")
    public RestBean<Object> devices(@RequestParam LocalDate day, @RequestParam(defaultValue="0") int service) {
        return new RestBean<>(resources.availability(access.current(request),day,service));
    }

    @PutMapping("/clinical/devices")
    public RestBean<Object> device(@RequestBody ExamResources.Device device) {
        resources.save(access.current(request),device);
        return new RestBean<>(true);
    }

    @PostMapping("/clinical/visits/{id}/orders/{line}/reserve")
    public RestBean<Object> reserve(@PathVariable long id, @PathVariable long line,
            @RequestBody ClinicalWorkflow.Reservation reservation) {
        workflow.reserve(access.current(request),id,line,reservation);
        return new RestBean<>(true);
    }

    @GetMapping("/clinical/specimens/{line}")
    public RestBean<Object> specimens(@PathVariable long line) {
        return new RestBean<>(resources.trace(access.current(request), line));
    }

    @GetMapping("/visits/{id}/draft")
    public RestBean<Object> draft(@PathVariable long id) {
        return new RestBean<>(drafts.draft(access.current(request), id));
    }

    @PutMapping("/visits/{id}/draft")
    public RestBean<Object> saveDraft(@PathVariable long id, @RequestBody Draft d) {
        return new RestBean<>(drafts.saveDraft(access.current(request), id, d));
    }

    @DeleteMapping("/visits/{id}/draft")
    public RestBean<Object> clearDraft(@PathVariable long id, @RequestParam int revision) {
        return new RestBean<>(drafts.clearDraft(access.current(request), id, revision));
    }

    @GetMapping("/rx-groups")
    public RestBean<Object> groups() {
        return new RestBean<>(groups.list(access.current(request)));
    }

    @PutMapping("/rx-groups")
    public RestBean<Object> saveGroup(@RequestBody PrescriptionGroups.Group group) {
        groups.save(access.current(request), group);
        return new RestBean<>(true);
    }

    @DeleteMapping("/rx-groups/{id}")
    public RestBean<Object> removeGroup(@PathVariable long id, @RequestParam int revision) {
        groups.remove(access.current(request), id, revision);
        return new RestBean<>(true);
    }

    @PostMapping("/visits/{id}/rx-groups")
    public RestBean<Object> orderGroup(@PathVariable long id, @RequestBody PrescriptionGroups.Selection selection) {
        visits.orderGroup(access.current(request), id, selection);
        return new RestBean<>(id);
    }

    @GetMapping("/visits/{id}/orders/{line}/workflow")
    public RestBean<Object> inspect(@PathVariable long id, @PathVariable long line) {
        return new RestBean<>(workflow.inspect(access.current(request), id, line));
    }

    @PostMapping("/visits/{id}/orders/{line}/workflow")
    public RestBean<Object> advance(@PathVariable long id, @PathVariable long line,
            @RequestBody ClinicalWorkflow.Step step) {
        visits.advance(access.current(request), id, line, step);
        return new RestBean<>(line);
    }
}

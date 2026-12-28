package cn.dongruan.his;

import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
class AssistantFeedbackController {
    private final Access access;
    private final AssistantSignals signals;

    AssistantFeedbackController(Access access, AssistantSignals signals) {
        this.access = access;
        this.signals = signals;
    }

    @PostMapping("/api/help/feedback")
    RestBean<Boolean> vote(HttpServletRequest request, @RequestBody AssistantSignals.Vote vote) {
        var session = access.session(request);
        access.limit("assistant:vote:" + session.id(), 25);
        signals.vote(session, vote);
        return new RestBean<>(true);
    }
}

package cn.dongruan.his;

import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/nursing")
public class NursingController {
    private final Access access;
    private final NursingService nursing;
    NursingController(Access access,NursingService nursing){this.access=access;this.nursing=nursing;}

    @GetMapping
    public RestBean<List<NursingService.DeskLine>> desk(HttpServletRequest request) {
        return new RestBean<>(nursing.desk(access.current(request)));
    }

    @PostMapping("/{id}")
    public RestBean<Boolean> act(@PathVariable long id,@RequestBody NursingService.Command command,HttpServletRequest request) {
        nursing.submit(access.current(request),id,command);
        return new RestBean<>(true);
    }
}

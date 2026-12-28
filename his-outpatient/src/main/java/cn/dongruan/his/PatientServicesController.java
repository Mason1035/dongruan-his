package cn.dongruan.his;

import cn.dongruan.his.common.RestBean;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PatientServicesController {
    private final Access access;
    private final HttpServletRequest request;
    private final PatientServices care;
    PatientServicesController(Access access,HttpServletRequest request,PatientServices care) {
        this.access=access; this.request=request; this.care=care;
    }
    @PutMapping("/patient/preference")
    RestBean<Object> prefer(@RequestBody PatientServices.Choice choice) {
        care.choose(access.current(request),choice);
        return new RestBean<>(true);
    }
    @PostMapping("/patient/feedback/{id}")
    RestBean<Object> feedback(@PathVariable long id,@RequestBody PatientServices.Rating rating) {
        care.rate(access.current(request),id,rating);
        return new RestBean<>(true);
    }
    @PutMapping("/admin/doctor-introduction")
    RestBean<Object> update(@RequestBody PatientServices.Bio bio) {
        care.profile(access.current(request),bio);
        return new RestBean<>(true);
    }
    @GetMapping("/admin/service-feedback")
    RestBean<Object> stat(@RequestParam LocalDate from,@RequestParam LocalDate to) {
        return new RestBean<>(care.statistics(access.current(request),from,to));
    }
}

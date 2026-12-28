package cn.dongruan.his;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class Entrances {
    @GetMapping({"/patient", "/admin", "/workbench", "/patient/", "/admin/", "/workbench/"})
    String view() {
        return "forward:/index.html";
    }
}

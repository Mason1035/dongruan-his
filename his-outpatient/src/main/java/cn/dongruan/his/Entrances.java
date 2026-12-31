package cn.dongruan.his;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class Entrances {
    @GetMapping({"/patient", "/admin", "/workbench", "/patient/", "/admin/", "/workbench/"})
    String view(HttpServletResponse response) {
        // These extensionless URLs serve the same entry document as /index.html.
        response.setHeader("Cache-Control", "no-store");
        return "forward:/index.html";
    }
}

package cn.dongruan.his;

import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class Headers extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Content-Security-Policy",
                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        if (req.getRequestURI().startsWith("/api/") || req.getRequestURI().equals("/")
                || req.getRequestURI().endsWith("html"))
            res.setHeader("Cache-Control", "no-store");
        if (Access.https(req)) {
            res.setHeader("Strict-Transport-Security", "max-age=31536000");
        } else if (!Access.directLocal(req)) {
            // The TLS edge owns redirects. Never redirect credentials to an untrusted Host.
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.setHeader("Cache-Control", "no-store");
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"status\":403,\"msg\":\"请通过 HTTPS 访问\"}");
            return;
        }
        chain.doFilter(req, res);
    }
}

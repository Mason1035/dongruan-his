package cn.dongruan.his.patient;

import java.net.URI;
import java.util.regex.Pattern;

/** All UI assets come from the APK. Only the patient's existing API may use the network. */
final class EndpointPolicy {
    static final String PRIMARY = "https://139.196.97.26";
    static final String SECONDARY = "https://dongruanyun.xyz";
    static final String ENTRY = "/patient";
    enum Kind { PAGE, ASSET, SERVICE, DENIED }
    private static final Pattern ASSET = Pattern.compile(
        "/(?:mark\\.svg|avatar\\.svg|campus\\.svg|sctcm-campus\\.jpg|assets/[A-Za-z0-9_-]+\\.(?:js|css|woff2|png|jpg|svg))");
    private static final Pattern READ = Pattern.compile(
        "/api/(?:hello|board|screen/events|account/(?:family|phone)|appointments/week|visits/[0-9]+"
        + "|payments/[A-Za-z0-9_-]{1,100}|clinical/(?:plans|devices))");
    private static final Pattern POST = Pattern.compile(
        "/api/(?:login|logout|help(?:/feedback)?|messages/read|bulletins/[0-9]+/read"
        + "|account/(?:register|password|invite|link|switch|card/(?:issue|status|revoke)"
        + "|phone/(?:register-code|reset-code|reset-password|bind-code|bind|unbind))"
        + "|appointments/(?:waitlist|[0-9]+/check-in)|visits/[0-9]+/(?:transition|intake)"
        + "|clinical/visits/[0-9]+/(?:plans/reply|orders/[0-9]+/reserve)"
        + "|nursing/[0-9]+|patient/feedback/[0-9]+|payments(?:/[A-Za-z0-9_-]{1,100}/(?:ticket|cancel|simulate))?)");
    private static final Pattern PUT = Pattern.compile("/api/(?:patient/preference|appointments/[0-9]+/reschedule)");
    private static final Pattern DELETE = Pattern.compile("/api/(?:account/family|appointments/waitlist)/[0-9]+");

    final String origin;
    private final URI server;
    EndpointPolicy(boolean secondary) {
        origin = secondary ? SECONDARY : PRIMARY;
        server = URI.create(origin);
    }

    Kind classify(String raw, String method, boolean mainFrame, String portal) {
        if (raw == null || raw.length() > 4096) return Kind.DENIED;
        try {
            URI uri = URI.create(raw);
            if (!server.getScheme().equals(uri.getScheme()) ||
                !server.getRawAuthority().equals(uri.getRawAuthority())) return Kind.DENIED;
            String path = uri.getRawPath();
            if (mainFrame) {
                return "GET".equals(method) && ENTRY.equals(path) && uri.getRawQuery() == null
                    ? Kind.PAGE : Kind.DENIED;
            }
            if ("GET".equals(method) && ASSET.matcher(path).matches() && uri.getRawQuery() == null)
                return Kind.ASSET;
            if (!"patient".equals(portal) && !"/api/screen/events".equals(path)) return Kind.DENIED;
            boolean permitted = ("GET".equals(method) && READ.matcher(path).matches())
                || ("POST".equals(method) && POST.matcher(path).matches())
                || ("PUT".equals(method) && PUT.matcher(path).matches())
                || ("DELETE".equals(method) && DELETE.matcher(path).matches());
            return permitted ? Kind.SERVICE : Kind.DENIED;
        } catch (IllegalArgumentException invalid) {
            return Kind.DENIED;
        }
    }
}

package cn.dongruan.his.patient;

import static cn.dongruan.his.patient.EndpointPolicy.Kind.*;

public final class EndpointPolicyTest {
    private static int checks;
    private static void check(boolean passed) {
        if (!passed) throw new AssertionError("Endpoint check " + (checks + 1));
        checks++;
    }
    public static void main(String[] args) {
        for (boolean alt : new boolean[]{false, true}) {
            EndpointPolicy p = new EndpointPolicy(alt);
            String root = p.origin;
            check(root.startsWith("https://"));
            check(p.classify(root + "/patient#/records", "GET", true, null) == PAGE);
            check(p.classify(root + "/assets/index-7aBm_5.js", "GET", false, null) == ASSET);
            check(p.classify(root + "/api/board?day=2030-05-01", "GET", false, "patient") == SERVICE);
            check(p.classify(root + "/api/login", "POST", false, "patient") == SERVICE);
            check(p.classify(root + "/api/appointments/2/reschedule", "PUT", false, "patient") == SERVICE);
            check(p.classify(root + "/api/account/family/2?trustee=true", "DELETE", false, "patient") == SERVICE);
            check(p.classify(root + "/api/account/phone/reset-password", "POST", false, "patient") == SERVICE);
            check(p.classify(root + "/api/clinical/visits/2/plans/reply", "POST", false, "patient") == SERVICE);
            check(p.classify(root + "/api/payments/DR-109/simulate", "POST", false, "patient") == SERVICE);
            check(p.classify(root + "/api/screen/events", "GET", false, null) == SERVICE);
            for (String role : new String[]{null, "admin", "workbench", ""})
                check(p.classify(root + "/api/login", "POST", false, role) == DENIED);
            for (String url : new String[]{
                root + "/admin", root + "/workbench", root + "/", root + "/patient?portal=admin",
                root + ".example.org/patient", root + "@example.org/patient", root + ":9443/patient",
                new EndpointPolicy(!alt).origin + "/patient", root.replace("https:", "http:") + "/patient",
                "file:///android_asset/index.html", "about:blank", "intent://other", "data:text/html,sample",
                root + "/assets/../patient", root + "/assets/%2Findex.js", root + "/assets/file.html",
                root + "/api/account/window-code", root + "/api/account/phone/reset-code",
                root + "/api/account/phone/register-code", root + "/api/account/phone/bind-code",
                root + "/api/demo/DOCTOR", root + "/api/admin/settings", root + "/api/account/reissue",
                root + "/api/visits/7/orders", root + "/api/visits/7/diagnosis", root + "/api/visits/7/note",
                root + "/api/clinical/visits/7/plans/set", root + "/api/account/card/read",
                root + "/api/simulator/submit", root + "/api/board/../admin", root + "/api/unknown"
            }) {
                check(p.classify(url, "GET", true, "patient") == DENIED);
                for (String method : new String[]{"GET", "POST", "PUT", "DELETE"})
                    check(p.classify(url, method, false, "patient") == DENIED);
            }
        }
        System.out.println("Patient route policy OK (" + checks + ")");
    }
}

package cn.dongruan.his.patient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class PatientExportTest {
    private static String wrap(String ext, String text) {
        return "file:" + ext + ":" + Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void verify(String ext, String mime, String content) {
        PatientExport export = PatientExport.parse(wrap(ext, content));
        if (!export.name.endsWith("." + ext) || !mime.equals(export.mime) ||
            !content.equals(new String(export.bytes, StandardCharsets.UTF_8))) throw new AssertionError(ext);
    }

    public static void main(String[] args) {
        verify("pdf", "application/pdf", "%PDF-1.4\n%%EOF\n");
        verify("ics", "text/calendar", "BEGIN:VCALENDAR\r\nSUMMARY:门诊预约提醒\r\nEND:VCALENDAR\r\n");
        verify("svg", "image/svg+xml", "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>");
        for (String bad : new String[]{null, "", "file:pdf:", "file:pdf:invalid!", "file:ics:aa",
                wrap("html", "<html>"), wrap("txt", "hello"), wrap("pdf", "<svg/>"),
                wrap("svg", "%PDF-1.4"), wrap("ics", "<svg/>"), wrap("../", "invalid"),
                "file:pdf:" + "A".repeat(14 * 1024 * 1024)}) {
            try {
                PatientExport.parse(bad);
                throw new AssertionError("Invalid export accepted");
            } catch (IllegalArgumentException correct) {
                // The file picker must not be launched.
            }
        }
        System.out.println("Patient export policy OK");
    }
}

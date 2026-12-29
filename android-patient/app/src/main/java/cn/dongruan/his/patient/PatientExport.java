package cn.dongruan.his.patient;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** The WebView may choose only an export type. The app owns its name and MIME type. */
final class PatientExport {
    private static final int LIMIT = 10 * 1024 * 1024;
    final String name, mime;
    final byte[] bytes;

    private PatientExport(String name, String mime, byte[] bytes) {
        this.name = name;
        this.mime = mime;
        this.bytes = bytes;
    }

    static PatientExport parse(String message) {
        if (message == null || !message.startsWith("file:") || message.length() <= 9
            || message.length() > (LIMIT + 2) / 3 * 4 + 9 || message.charAt(8) != ':')
            throw new IllegalArgumentException();
        String name, mime, prefix;
        switch (message.substring(5, 8)) {
            case "pdf": name = "东软云医院-门诊单据.pdf"; mime = "application/pdf"; prefix = "%PDF-"; break;
            case "ics": name = "东软云医院-预约提醒.ics"; mime = "text/calendar"; prefix = "BEGIN:VCALENDAR"; break;
            case "svg": name = "东软云医院-教学影像.svg"; mime = "image/svg+xml"; prefix = "<svg"; break;
            default: throw new IllegalArgumentException();
        }
        byte[] data = Base64.getDecoder().decode(message.substring(9));
        if (data.length > LIMIT || data.length < prefix.length()
            || !new String(data, 0, prefix.length(), StandardCharsets.US_ASCII).equals(prefix)) {
            Arrays.fill(data, (byte) 0);
            throw new IllegalArgumentException();
        }
        return new PatientExport(name, mime, data);
    }
}

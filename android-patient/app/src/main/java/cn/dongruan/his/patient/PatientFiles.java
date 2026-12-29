package cn.dongruan.his.patient;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/** Save through the system picker. No storage permission or silent export to Downloads. */
final class PatientFiles {
    private static final int CREATE = 126;
    private final Activity activity;
    private byte[] pending;

    PatientFiles(Activity activity) { this.activity = activity; }

    void chooseDestination(String message) {
        if (pending != null) return;
        try {
            PatientExport file = PatientExport.parse(message);
            pending = file.bytes;
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(file.mime).putExtra(Intent.EXTRA_TITLE, file.name);
            activity.startActivityForResult(create, CREATE);
        } catch (IllegalArgumentException invalid) {
            dispose();
            tip("文件内容不完整，请重新生成。");
        } catch (RuntimeException error) {
            dispose();
            tip("无法打开文件选择器，请检查设备的文件应用。");
        }
    }

    void result(int request, int status, Intent reply) {
        if (request != CREATE) return;
        Uri target = reply == null ? null : reply.getData();
        if (status != Activity.RESULT_OK || target == null || !"content".equals(target.getScheme())) {
            dispose();
            return;
        }
        if (pending == null) {
            tip("页面已重新启动，请重新下载。");
            return;
        }
        final byte[] bytes = pending;
        pending = null;
        new Thread(() -> {
            try {
                try (OutputStream out = activity.getContentResolver().openOutputStream(target, "wt")) {
                    if (out == null) throw new IOException();
                    out.write(bytes);
                }
                activity.runOnUiThread(() -> tip("文件已保存"));
            } catch (IOException | RuntimeException error) {
                activity.runOnUiThread(() -> tip("保存失败，请检查可用空间或另选文件夹。"));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }, "patient-save").start();
    }

    private void tip(String text) {
        if (!activity.isDestroyed()) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    void dispose() {
        if (pending != null) Arrays.fill(pending, (byte) 0);
        pending = null;
    }
}

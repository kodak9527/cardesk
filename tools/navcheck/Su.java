package com.cardesk.navcheck;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 车机上的 su 通道。
 *
 * 不少车机固件自带 su，应用可以直接借它执行一条 root 命令，
 * 比借 adbd 协议稳得多。su 不存在、没权限或卡在授权弹窗上都返回 null。
 */
public final class Su {

    static final String TAG = "NavHeal";
    private static final String NL = String.valueOf((char) 10);

    private static Boolean available;

    private Su() { }

    public static boolean rootAvailable() {
        if (available != null) return available;
        String out = run("id -u", 6000);
        available = out != null && out.trim().endsWith("0");
        Log.i(TAG, "su root available=" + available + " out=" + (out == null ? "null" : out.trim()));
        return available;
    }

    public static String run(String command, int timeoutMs) {
        String[][] variants = {
                {"/system/bin/su", "-c", command},
                {"su", "-c", command},
                {"su", "0", command},
                {"/system/xbin/su", "-c", command},
                {"/system/bin/su", command},
        };
        for (String[] variant : variants) {
            String out = exec(variant, timeoutMs);
            if (out != null && !out.trim().isEmpty()) return out;
        }
        return null;
    }

    static String exec(String[] cmd, int timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).start();
            p.getOutputStream().close();
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread out = pump(proc.getInputStream(), sb);
            Thread err = pump(proc.getErrorStream(), sb);
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                return null;
            }
            out.join(400);
            err.join(400);
            return sb.toString();
        } catch (Throwable t) {
            if (p != null) p.destroyForcibly();
            return null;
        }
    }

    private static Thread pump(final java.io.InputStream in, final StringBuilder sb) {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BufferedReader r = new BufferedReader(new InputStreamReader(in));
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append(NL);
                    r.close();
                } catch (Throwable ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }
}

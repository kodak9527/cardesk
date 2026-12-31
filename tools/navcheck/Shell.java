package com.cardesk.navcheck;

import android.util.Log;

/**
 * 一条能执行 shell 命令的通道。
 *
 * 优先用 su：不少车机固件自带 su，应用直接借它跑 root 命令最稳。
 * su 不可用时退回到借车机本机 adbd 执行（AdbShell），同样要求 adbd 以 root 运行。
 * 两条路都拿不到 root 时 pick() 返回 null，调用方只能退回软件手段。
 */
public abstract class Shell {

    private static Shell cached;
    private static boolean probed;

    public abstract String name();

    /** 执行一条命令并返回输出；失败返回 null */
    public abstract String run(String command, int timeoutMs);

    /**
     * 取一条 root 通道。结果只探测一次并缓存，
     * 免得每次调用都去试探 su 和 adbd。
     */
    public static synchronized Shell pick() {
        if (!probed) {
            probed = true;
            if (Su.rootAvailable()) {
                cached = new Shell() {
                    @Override public String name() { return "su"; }
                    @Override public String run(String command, int timeoutMs) {
                        return Su.run(command, timeoutMs);
                    }
                };
            } else if (AdbShell.rootShellAvailable()) {
                cached = new Shell() {
                    @Override public String name() { return "adb"; }
                    @Override public String run(String command, int timeoutMs) {
                        return AdbShell.run(command, timeoutMs);
                    }
                };
            }
            Log.i("NavHeal", "root shell channel=" + (cached == null ? "none" : cached.name()));
        }
        return cached;
    }
}

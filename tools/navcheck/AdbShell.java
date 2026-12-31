package com.cardesk.navcheck;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 通过车机本机的 adbd 执行一条 shell 命令。
 *
 * 用途只有一个：车机 adbd 以 root 运行时，守护进程借它重启 GNSS HAL 服务。
 * 这是用户明确授权的动作，且只在停摆时做一次，不修改任何系统文件、分区或 SELinux。
 * adbd 不是 root 时（本方法返回 null），恢复阶梯退回到软件手段或 su 通道。
 *
 * adb 协议（客户端侧）：
 *   1) 发 "host:transport:<令牌>" 请求传输通道，服务端回 OKAY
 *   2) 发 "shell:<命令>" 请求 shell 服务，服务端回 OKAY 后持续输出直到关闭连接
 * 请求报文格式统一为 4 位十六进制长度 + 载荷。
 */
public final class AdbShell {

    static final String TAG = "NavHeal";
    /** 车机 adbd 可能监听的本机端口 */
    private static final int[] LOCAL_PORTS = {15555, 5555};

    private AdbShell() { }

    /** 探测 adbd 是否可用且以 root 运行。 */
    public static boolean rootShellAvailable() {
        String out = run("id -u", 5000);
        boolean root = out != null && out.trim().endsWith("0");
        Log.i(TAG, "adb root available=" + root);
        return root;
    }

    /**
     * 执行一条命令并返回其标准输出。
     *
     * @return 命令输出，失败时返回 null
     */
    public static String run(String command, int timeoutMs) {
        for (int port : LOCAL_PORTS) {
            for (String host : hosts(port)) {
                for (String transport : transports(port)) {
                    String out = runOn(host, port, transport, command, timeoutMs);
                    if (out != null) {
                        Log.i(TAG, "adb shell via " + host + ":" + port + " transport=" + transport);
                        return out;
                    }
                }
            }
        }
        return null;
    }

    /** 候选主机：本机回环，加上本机自己的 IPv4 地址。 */
    private static List<String> hosts(int port) {
        Set<String> out = new LinkedHashSet<>();
        out.add("127.0.0.1");
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                Enumeration<InetAddress> addresses = ni.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address.isLoopbackAddress() || address.isLinkLocalAddress()) continue;
                    String host = address.getHostAddress();
                    if (host != null && host.indexOf(':') < 0) out.add(host);
                }
            }
        } catch (Throwable ignored) { }
        return new ArrayList<>(out);
    }

    /** 候选传输令牌：adbd 认得的几种写法都试一遍。 */
    private static List<String> transports(int port) {
        Set<String> out = new LinkedHashSet<>();
        out.add("local:");
        out.add("local");
        out.add("127.0.0.1:" + port);
        String serial = serial();
        if (serial != null && !serial.isEmpty()) out.add(serial);
        return new ArrayList<>(out);
    }

    /** 取设备序列号，作为 adbd 的传输令牌之一。反射调用，拿不到就算了。 */
    private static String serial() {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            Object value = properties.getMethod("get", String.class).invoke(null, "ro.serialno");
            if (value instanceof String && !((String) value).isEmpty()
                    && !"unknown".equals(value)) {
                return (String) value;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String runOn(String host, int port, String transport, String command, int timeoutMs) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            if (!request(out, in, "host:transport:" + transport)) return null;
            if (!request(out, in, "shell:" + command)) return null;

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
                if (buffer.size() > 64 * 1024) break;
            }
            return buffer.toString("UTF-8");
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** 发送一条请求并校验应答。 */
    private static boolean request(OutputStream out, InputStream in, String payload) throws IOException {
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        out.write(String.format("%04x", body.length).getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();

        byte[] reply = new byte[4];
        if (!readFully(in, reply, 4)) return false;
        String status = new String(reply, StandardCharsets.US_ASCII);
        if ("OKAY".equals(status)) return true;
        if ("FAIL".equals(status)) {
            byte[] lengthBytes = new byte[4];
            if (readFully(in, lengthBytes, 4)) {
                int length = Integer.parseInt(new String(lengthBytes, StandardCharsets.US_ASCII), 16);
                byte[] message = new byte[Math.max(0, length)];
                readFully(in, message, message.length);
            }
        }
        return false;
    }

    private static boolean readFully(InputStream in, byte[] buffer, int length) throws IOException {
        int offset = 0;
        while (offset < length) {
            int read = in.read(buffer, offset, length - offset);
            if (read < 0) return false;
            offset += read;
        }
        return true;
    }
}

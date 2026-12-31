package com.cardesk.navcheck;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 通过车机本机的 adbd 执行一条 shell 命令。
 *
 * 用途只有一个：车机 adbd 以 root 运行时，守护进程借它重启 GNSS HAL 服务。
 * 这是用户明确授权的动作，且只在停摆时做一次，不修改任何系统文件、分区或 SELinux。
 * adbd 不是 root 时（本方法返回 null），恢复阶梯退回到软件手段。
 *
 * adb 协议（客户端侧）：
 *   1) 新版：先发 CNXN 握手包（"host::features=..."），读掉服务端的 CNXN
 *      旧版：直接发请求
 *   2) 发 "host:transport:<令牌>" 请求传输通道，服务端回 OKAY
 *   3) 发 "shell:<命令>" 请求 shell 服务，服务端回 OKAY 后持续输出直到关闭连接
 * 请求报文格式统一为 4 位十六进制长度 + 载荷。
 */
public final class AdbShell {

    /** 车机 adbd 可能监听的本机端口。 */
    private static final int[] LOCAL_PORTS = {15555, 5555};
    /** 传输通道令牌，逐个尝试。 */
    private static final String[] TRANSPORTS = {"local:", "local", "127.0.0.1:15555"};

    private AdbShell() { }

    /** 探测 adbd 是否可用且以 root 运行。 */
    public static boolean rootShellAvailable() {
        String out = run("id -u", 5000);
        return out != null && out.trim().equals("0");
    }

    /**
     * 执行一条命令并返回其标准输出。
     *
     * @return 命令输出，失败时返回 null
     */
    public static String run(String command, int timeoutMs) {
        for (int port : LOCAL_PORTS) {
            for (String transport : TRANSPORTS) {
                String out = runOnPort(port, transport, command, timeoutMs);
                if (out != null) return out;
            }
        }
        return null;
    }

    private static String runOnPort(int port, String transport, String command, int timeoutMs) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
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

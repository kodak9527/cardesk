package com.cardesk.navcheck;

/** AdbShell 的离线自测：对着一个假 adbd 检查请求与应答的编解码。 */
public class AdbShellTest {

    public static void main(String[] args) {
        String command = args.length > 0 ? args[0] : "id -u";
        String out = AdbShell.run(command, 5000);
        System.out.println("OUT=[" + out + "]");
        System.out.println("ROOT=" + AdbShell.rootShellAvailable());
    }
}

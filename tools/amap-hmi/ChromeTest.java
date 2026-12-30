package com.autonavi.amapauto;

public final class ChromeTest {
    public static void main(String[] args) {
        for (int request = 0; request <= 0xffff; request++) {
            int normal = CardeskChrome.flags(request, false);
            int full = CardeskChrome.flags(request, true);
            if ((normal & 0x1807) != 0 || (full & 0x1706) != 0x1706
                    || (normal & 0x2010) != (request & 0x2010)
                    || (full & 0x2010) != (request & 0x2010)
                    || CardeskChrome.flags(full, false) != normal
                    || CardeskChrome.flags(normal, true) != full) {
                throw new AssertionError(Integer.toHexString(request));
            }
        }
        System.out.println("Passed 65536 UI requests in both modes and both transitions");
    }
}

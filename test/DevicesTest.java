package dev.midnightbeam;

public class DevicesTest {
    public static void main(String[] args) {
        ok(Devices.HOST, "192.168.1.5", true);
        ok(Devices.HOST, "tv-salotto.local", true);
        ok(Devices.HOST, "", false);
        ok(Devices.HOST, "fe80::1", false);
        ok(Devices.HOST, "a:8765", false);
        ok(Devices.HOST, "a b", false);
        ok(Devices.HOST, "a/b", false);
        ok(Devices.HOST, rep('a', 253), true);
        ok(Devices.HOST, rep('a', 254), false);
        ok(Devices.KEY, "0123abcdef", true);
        ok(Devices.KEY, "ABC", false);
        ok(Devices.KEY, "", false);
        ok(Devices.KEY, rep('a', 128), true);
        ok(Devices.KEY, rep('a', 129), false);
        eq("ab", Devices.cleanName("a\u0000\tb\n"));
        eq("x", Devices.cleanName("  x "));
        eq(rep('n', 40), Devices.cleanName(rep('n', 60)));
        eq(null, Devices.cleanName(null));
        System.out.println("DevicesTest ok");
    }

    private static String rep(char c, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    private static void ok(java.util.regex.Pattern p, String s, boolean want) {
        if (p.matcher(s).matches() != want) throw new AssertionError(p + " on '" + s + "' want " + want);
    }

    private static void eq(String want, String got) {
        if (want == null ? got != null : !want.equals(got)) throw new AssertionError("got " + got + " want " + want);
    }
}

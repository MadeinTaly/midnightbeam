package dev.midnightbeam;

public class WebhookTest {
    public static void main(String[] args) {
        eq("http://example.com/x", " example.com/x ");
        eq("https://example.com", "https://example.com");
        eq("HTTP://EXAMPLE.com", "HTTP://EXAMPLE.com");
        eq("http://192.168.1.5:8123/api/webhook/a?b=c", "192.168.1.5:8123/api/webhook/a?b=c");
        eq("", "");
        eq("", "   ");
        eq(null, "ftp://example.com");
        eq(null, "file:///etc/passwd");
        eq(null, "javascript://x");
        eq(null, "http://a b");
        eq(null, "http://");
        eq("http://" + rep(493), rep(493));
        eq(null, "http://" + rep(494));
        System.out.println("WebhookTest ok");
    }

    private static String rep(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append('a');
        return b.toString();
    }

    private static void eq(String want, String in) {
        String got = DimService.normalizeWebhook(in);
        if (want == null ? got != null : !want.equals(got)) throw new AssertionError("'" + in + "' -> " + got + ", want " + want);
    }
}

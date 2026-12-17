package dev.midnightbeam;

public class LinkTest {
    public static void main(String[] args) {
        check(LinkProvider.newer(2, 1), "newer change wins");
        check(!LinkProvider.newer(1, 2), "older change loses");
        check(!LinkProvider.newer(0, 0), "equal times: nothing moves");
        check(LinkProvider.newer(1, 0), "first recorded change beats never");
        System.out.println("LinkTest ok");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}

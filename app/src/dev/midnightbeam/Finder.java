package dev.midnightbeam;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Finds a paired TV whose address changed (DHCP gives it a new one after a reboot): probes the phone's /24 subnet
 * on the TV's port and asks /api/info with the saved pairing key. Only that TV accepts the key, so the first
 * host answering 200 with an info JSON (with the saved network id, when known) is the right one. Takes about 3 s; each device is searched at most once a minute.
 * No inner or anonymous classes (see MainActivity): the probes are this class's own instances.
 */
final class Finder implements Runnable {
    private static final int THREADS = 32;
    private static final int CONNECT_MS = 350;
    private static final Map<String, Long> LAST = new HashMap<>();

    private final String prefix;
    private final int from;
    private final int to;
    private final String skip;
    private final int port;
    private final String key;
    private final String did;
    private final AtomicReference<String> found;

    private Finder(String prefix, int from, int to, String skip, int port, String key, String did, AtomicReference<String> found) {
        this.prefix = prefix;
        this.from = from;
        this.to = to;
        this.skip = skip;
        this.port = port;
        this.key = key;
        this.did = did;
        this.found = found;
    }

    /**
     * New address of the device with this id ("host:port"), key and network id (did, "" if not known), or null (not
     * found, or searched recently).
     */
    static String find(String id, String oldHost, int port, String key, String did) {
        String me = RemoteServer.localIp();
        if (me == null) return null;
        synchronized (LAST) { // check and mark at once: parallel requests for one device start a single scan
            Long last = LAST.get(id);
            long now = System.currentTimeMillis();
            if (last != null && now - last < 60000) return null;
            LAST.put(id, now);
        }
        String prefix = me.substring(0, me.lastIndexOf('.') + 1);
        AtomicReference<String> found = new AtomicReference<>();
        Thread[] threads = new Thread[THREADS];
        int per = (254 + THREADS - 1) / THREADS;
        for (int t = 0; t < THREADS; t++) {
            int from = 1 + t * per;
            threads[t] = new Thread(new Finder(prefix, from, Math.min(254, from + per - 1), oldHost, port, key, did, found),
                    "midnightbeam-find");
            threads[t].setDaemon(true);
            threads[t].start();
        }
        long deadline = System.currentTimeMillis() + 6000;
        for (Thread th : threads) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0 || found.get() != null) break;
            try {
                th.join(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return found.get();
    }

    /** True if host:port answers /api/info to this key with exactly this device id. */
    static boolean verify(String host, int port, String key, String id) {
        return isTv(host, port) && id.equals(infoId(host, port, key, 1500, 2000));
    }

    /** True if host:port answers a keyless /api/info like a MidnightBeam TV: 403 {"error":"pairing key"}. */
    private static boolean isTv(String host, int port) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + host + ":" + port + "/api/info").openConnection();
            c.setConnectTimeout(800);
            c.setReadTimeout(1500);
            if (c.getResponseCode() != 403) return false;
            try (java.io.InputStream in = c.getErrorStream()) {
                if (in == null) return false;
                byte[] buf = new byte[256];
                int n = in.read(buf);
                return n > 0 && new String(buf, 0, n, "UTF-8").equals("{\"error\":\"pairing key\"}");
            }
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Device id in host:port's /api/info answer to this key ("" if it has none), null if it is not a 200 info JSON. */
    private static String infoId(String host, int port, String key, int connectMs, int readMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + host + ":" + port + "/api/info").openConnection();
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("X-Key", key);
            if (c.getResponseCode() != 200) return null;
            try (java.io.InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < 8192) b.write(buf, 0, n);
                return new org.json.JSONObject(b.toString("UTF-8")).optString("id");
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    @Override
    public void run() {
        for (int i = from; i <= to && found.get() == null; i++) {
            String host = prefix + i;
            if (host.equals(skip)) continue;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), CONNECT_MS);
            } catch (Exception e) {
                continue; // nothing listening there
            }
            // not any server answering 200: an info JSON, and from the same device when its network id is known
            if (!isTv(host, port)) continue; // the key goes only to a MidnightBeam TV
            String id = infoId(host, port, key, 800, 1500);
            if (id != null && (did == null || did.isEmpty() || did.equals(id))) found.compareAndSet(null, host);
        }
    }
}

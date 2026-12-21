package dev.midnightbeam;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Finds MidnightBeam TVs on the local network with mDNS / DNS-SD while the phone screen is open (like the WLED app:
 * NsdManager discovery plus a Wi-Fi multicast lock, services resolved one at a time). A saved TV seen at a new
 * address is moved there at once; TVs not saved yet are listed for "Add device" (GET /api/discovered).
 */
final class Discovery implements Runnable {
    /** Devices seen in this session, by id: {id, name, type, host, port}. */
    private static final Map<String, JSONObject> FOUND = new LinkedHashMap<>();

    /** Discovery is running (dev debug channel). */
    static volatile boolean active;

    private static final java.util.Set<String> PENDING = new java.util.HashSet<>();

    private final NsdManager nsd;
    private final WifiManager.MulticastLock lock;
    private final SharedPreferences prefs;
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private Listener listener; // a fresh one per start(): NsdManager rejects a listener still being stopped
    private boolean running;
    /** The resolve in flight, a fresh one each: one that never answers (seen on some phones) is given up on. */
    private Resolver resolver;
    private long resolveStart;
    private static final long RESOLVE_MS = 10000;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());

    Discovery(Context context, SharedPreferences prefs) {
        this.prefs = prefs;
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        lock = wifi == null ? null : wifi.createMulticastLock("midnightbeam-discovery");
        if (lock != null) lock.setReferenceCounted(false);
    }

    synchronized void start() {
        if (running || nsd == null) return;
        try {
            if (lock != null) lock.acquire();
            listener = new Listener(this);
            nsd.discoverServices(Advertiser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            running = true;
            active = true;
        } catch (RuntimeException e) {
            release();
        }
    }

    synchronized void stop() {
        if (!running) return;
        running = false;
        active = false;
        queue.clear();
        resolver = null;
        handler.removeCallbacks(this);
        try {
            nsd.stopServiceDiscovery(listener);
        } catch (RuntimeException ignored) {
        }
        release();
    }

    private void release() {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (RuntimeException ignored) {
        }
    }

    /** TVs seen on the network and not saved yet. */
    static String unsaved(SharedPreferences p) {
        JSONArray saved = Devices.load(p), out = new JSONArray();
        synchronized (FOUND) {
            for (JSONObject d : FOUND.values()) {
                boolean known = false;
                for (int i = 0; i < saved.length(); i++) {
                    JSONObject s = saved.optJSONObject(i);
                    if (s != null && (d.optString("id").equals(s.optString("did"))
                            || (d.optString("host").equals(s.optString("host")) && d.optInt("port") == s.optInt("port")))) {
                        known = true;
                    }
                }
                if (!known) out.put(d);
            }
        }
        return out.toString();
    }

    // ---- discovery ----

    private void serviceFound(Listener from, NsdServiceInfo service) {
        synchronized (this) {
            if (!running || from != listener) return;
            queue.add(service);
        }
        next();
    }

    private void startFailed(Listener from) {
        synchronized (this) {
            if (from != listener) return;
            running = false;
            active = false;
        }
        release();
    }

    /** Discovery callbacks of one start() (a plain class, see MainActivity). */
    private static final class Listener implements NsdManager.DiscoveryListener {
        private final Discovery d;

        Listener(Discovery d) {
            this.d = d;
        }

        @Override
        public void onServiceFound(NsdServiceInfo service) {
            d.serviceFound(this, service);
        }

        @Override
        public void onServiceLost(NsdServiceInfo service) {
        }

        @Override
        public void onDiscoveryStarted(String serviceType) {
        }

        @Override
        public void onDiscoveryStopped(String serviceType) {
        }

        @Override
        public void onStartDiscoveryFailed(String serviceType, int errorCode) {
            d.startFailed(this);
        }

        @Override
        public void onStopDiscoveryFailed(String serviceType, int errorCode) {
        }
    }

    /** Retry after a busy resolver, or a check on a resolve that may never answer (posted on the main thread). */
    @Override
    public void run() {
        next();
    }

    /** Resolves the queued services one at a time (older Android allows only one resolve at once). */
    private void next() {
        NsdServiceInfo s;
        Resolver r;
        synchronized (this) {
            if (queue.isEmpty() || !running) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (resolver != null && now - resolveStart < RESOLVE_MS) return;
            r = resolver = new Resolver(this);
            resolveStart = now;
            s = queue.poll();
        }
        handler.removeCallbacks(this);
        handler.postDelayed(this, RESOLVE_MS + 100);
        try {
            nsd.resolveService(s, r);
        } catch (RuntimeException e) {
            synchronized (this) {
                if (resolver == r) resolver = null;
            }
        }
    }

    private void resolved(Resolver from, NsdServiceInfo s) {
        synchronized (this) {
            if (from == resolver) resolver = null;
        }
        InetAddress a = s.getHost();
        Map<String, byte[]> attrs = s.getAttributes();
        byte[] idBytes = attrs == null ? null : attrs.get("id");
        if (a instanceof Inet4Address && idBytes != null) {
            String id = new String(idBytes, StandardCharsets.UTF_8);
            byte[] t = attrs.get("type");
            found(id, s.getServiceName(), t == null ? "tv" : new String(t, StandardCharsets.UTF_8), a.getHostAddress(), s.getPort());
        }
        next();
    }

    private void resolveFailed(Resolver from, NsdServiceInfo s, int errorCode) {
        synchronized (this) {
            if (from == resolver) resolver = null;
            if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && running) {
                queue.add(s); // another resolve still running (ours given up, or another app's): try again in a moment
                handler.removeCallbacks(this);
                handler.postDelayed(this, 1000); // not at once: that would loop on the failure as fast as it comes
                return;
            }
        }
        next();
    }

    /** Callbacks of one resolve (a plain class, see MainActivity). */
    private static final class Resolver implements NsdManager.ResolveListener {
        private final Discovery d;

        Resolver(Discovery d) {
            this.d = d;
        }

        @Override
        public void onServiceResolved(NsdServiceInfo s) {
            d.resolved(this, s);
        }

        @Override
        public void onResolveFailed(NsdServiceInfo s, int errorCode) {
            d.resolveFailed(this, s, errorCode);
        }
    }

    private void found(String id, String name, String type, String host, int port) {
        if (!id.matches("[0-9a-f]{1,32}")) return;
        try {
            JSONObject d = new JSONObject().put("id", id).put("name", Devices.cleanName(name)).put("type", type)
                    .put("host", host).put("port", port);
            synchronized (FOUND) {
                FOUND.put(id, d);
            }
        } catch (JSONException e) {
            return;
        }
        // a saved TV announced at a new address (DHCP after a reboot): follow it
        JSONArray saved = Devices.load(prefs);
        for (int i = 0; i < saved.length(); i++) {
            JSONObject s = saved.optJSONObject(i);
            if (s == null || !id.equals(s.optString("did"))) continue;
            if (!s.optString("host").equals(host) || s.optInt("port") != port) {
                // the announcement is unauthenticated: move only after the new host proves it is that device
                String pend = id + "@" + host + ":" + port;
                synchronized (PENDING) {
                    if (!PENDING.add(pend)) continue;
                }
                Thread t = new Thread(new Move(prefs, pend, s.optString("host"), port, host, s.optString("key"), id), "midnightbeam-move");
                t.setDaemon(true);
                t.start();
            }
        }
    }

    /** Verifies a moved device off the NSD thread, then moves the saved entry (a plain class, see MainActivity). */
    private static final class Move implements Runnable {
        private final SharedPreferences prefs;
        private final String pend;
        private final String oldHost;
        private final int port;
        private final String host;
        private final String key;
        private final String id;

        Move(SharedPreferences prefs, String pend, String oldHost, int port, String host, String key, String id) {
            this.prefs = prefs;
            this.pend = pend;
            this.oldHost = oldHost;
            this.port = port;
            this.host = host;
            this.key = key;
            this.id = id;
        }

        @Override
        public void run() {
            try {
                if (!Finder.verify(host, port, key, id)) return;
                Devices.move(prefs, oldHost, port, host);
                AppApi.noteMoved(oldHost + ":" + port, host + ":" + port);
            } finally {
                synchronized (PENDING) {
                    PENDING.remove(pend);
                }
            }
        }
    }

}

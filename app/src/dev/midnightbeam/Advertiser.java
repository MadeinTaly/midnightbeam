package dev.midnightbeam;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

/**
 * Announces this TV on the local network with mDNS / DNS-SD (service type _midnightbeam._tcp), the way WLED
 * devices announce themselves, so the phone app finds it at once and follows it when its address changes.
 * TXT record: id (random, stable, not secret) and type. The pairing key is never announced.
 */
final class Advertiser {
    static final String SERVICE_TYPE = "_midnightbeam._tcp";

    private final NsdManager nsd;
    private Listener listener; // a fresh one per start(): NsdManager rejects a listener still being unregistered
    private volatile boolean registered; // also cleared on the NSD thread, read by the debug channel

    Advertiser(Context context) {
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
    }

    synchronized void start(String name, String id, String type) {
        if (registered || nsd == null) return;
        NsdServiceInfo s = new NsdServiceInfo();
        s.setServiceName(name);
        s.setServiceType(SERVICE_TYPE);
        s.setPort(RemoteServer.PORT);
        s.setAttribute("id", id);
        s.setAttribute("type", type);
        try {
            listener = new Listener(this);
            nsd.registerService(s, NsdManager.PROTOCOL_DNS_SD, listener);
            registered = true;
            Dbg.log("advertiser", "register " + name);
        } catch (RuntimeException ignored) {
            // no mDNS on this box: the phone app still finds it with its fallback scan
        }
    }

    boolean registered() {
        return registered;
    }

    synchronized void stop() {
        if (!registered) return;
        registered = false;
        Dbg.log("advertiser", "unregister");
        try {
            nsd.unregisterService(listener);
        } catch (RuntimeException ignored) {
        }
    }

    private synchronized void failed(Listener from) {
        if (from == listener) registered = false;
        Dbg.log("advertiser", "registration failed");
    }

    /** Callbacks of one start() (a plain class, see MainActivity). */
    private static final class Listener implements NsdManager.RegistrationListener {
        private final Advertiser a;

        Listener(Advertiser a) {
            this.a = a;
        }

        @Override
        public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
            a.failed(this);
        }

        @Override
        public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
        }

        @Override
        public void onServiceRegistered(NsdServiceInfo serviceInfo) {
        }

        @Override
        public void onServiceUnregistered(NsdServiceInfo serviceInfo) {
        }
    }
}

package dev.midnightbeam;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * API of the phone app's own page (assets/app.html), answered only on loopback connections:
 *
 *   GET  /api/app        {"overlay":bool,"accessibilityHint":bool,"accessibility":bool,"sdk":n,"version":..}
 *                        for the setup and settings screens
 *   POST /api/app        {"upd":bool} and/or {"updBeta":bool}: the update-check switches of this phone
 *   GET  /api/discovered TVs announced on the network (mDNS, see Discovery) and not saved yet
 *   GET  /api/devices    saved devices [{"id":"host:port","name":..,"host":..,"port":..}] (keys stay in the app)
 *   POST /api/devices    {"op":"add","link":..} | {"op":"edit","id":..,"name":..,"type":..} (either) | {"op":"delete","id":..}
 *                        | {"op":"pair","host":..,"port":8765,"pin":"1234"}: trades the TV's PIN for its key (POST /api/pair on
 *                        the TV) and saves it; {"ok":true,"id":..} or {"ok":false,"error":"pin|closed|locked|unreachable"}
 *                        type: projector, tv, tablet, phone, monitor or other (icon only)
 *   ANY  /d/{host:port}/api/...   forwarded to that saved device with its pairing key; if it does not answer it is
 *                        searched on the local network (Finder) and, when found at a new address, the answer carries
 *                        the header X-Moved-To: {newhost:port}
 */
final class AppApi {
    /** Old id -> new id of TVs found at a new address while the app runs, for pages still using the old id. */
    private static final java.util.Map<String, String> MOVED = new java.util.concurrent.ConcurrentHashMap<>();

    static void noteMoved(String oldId, String newId) {
        MOVED.put(oldId, newId);
    }
    private static final String[] TYPES = {"projector", "tv", "tablet", "phone", "monitor", "other"};
    private static final String[] FORWARDED = {"/api/info", "/api/state", "/api/set", "/api/schedule", "/api/days", "/api/audio", "/api/sleep"};

    private AppApi() {
    }

    static String app(Context context) {
        String version = "";
        try {
            version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        try {
            return new JSONObject().put("overlay", Settings.canDrawOverlays(context))
                    .put("accessibilityHint", Compat.needsAccessibilityHint())
                    .put("accessibility", DimAccessibilityService.instance != null)
                    .put("sdk", android.os.Build.VERSION.SDK_INT)
                    .put("type", Compat.deviceType(context))
                    .put("version", version)
                    .put("updates", Updater.available(context))
                    .put("upd", Updater.enabled(context))
                    .put("updBeta", Updater.beta(context))
                    .put("betaStays", !Updater.beta(context) && version.contains("-")).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** POST /api/app {"upd":bool} and/or {"updBeta":bool}: the update switches of this phone (not of a TV). */
    static boolean setUpdates(Context context, JSONObject j) {
        if (!Updater.available(context) || !(j.has("upd") || j.has("updBeta"))) return false;
        if (j.has("upd")) Updater.setEnabled(context, j.optBoolean("upd"));
        if (j.has("updBeta")) Updater.setBeta(context, j.optBoolean("updBeta"));
        return true;
    }

    static String devices(SharedPreferences p) {
        JSONArray a = Devices.load(p), out = new JSONArray();
        try {
            for (int i = 0; i < a.length(); i++) {
                JSONObject d = a.optJSONObject(i);
                if (d == null) continue;
                out.put(new JSONObject().put("id", d.optString("host") + ":" + d.optInt("port"))
                        .put("name", d.optString("name")).put("host", d.optString("host")).put("port", d.optInt("port"))
                        .put("type", d.optString("type")).put("did", d.optString("did")));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return out.toString();
    }

    /** Changes the device list; returns the JSON answer, null if the request is not valid. */
    static String changeDevices(SharedPreferences p, JSONObject j) {
        String op = j.optString("op"), id = j.optString("id");
        if (op.equals("add")) {
            String added = Devices.addLink(p, Uri.parse(j.optString("link").trim()));
            return added == null ? null : "{\"ok\":true,\"id\":" + JSONObject.quote(added) + "}";
        }
        if (op.equals("pair")) return pair(p, j.optString("host"), j.optInt("port", RemoteServer.PORT), j.optString("pin"));
        JSONObject d = Devices.byId(p, id);
        if (d == null) return null;
        if (op.equals("edit")) {
            String n = Devices.cleanName(j.optString("name", null)), t = j.optString("type", null), did = j.optString("did", null);
            boolean typeOk = false;
            for (String x : TYPES) typeOk |= x.equals(t);
            boolean didOk = did != null && did.matches("[0-9a-f]{1,32}");
            if ((n == null || n.isEmpty()) && !typeOk && !didOk) return null;
            if (didOk) Devices.setField(p, d.optString("host"), d.optInt("port"), "did", did);
            if (n != null && !n.isEmpty()) Devices.rename(p, d.optString("host"), d.optInt("port"), n);
            if (typeOk) Devices.setType(p, d.optString("host"), d.optInt("port"), t);
        } else if (op.equals("delete")) {
            Devices.delete(p, d.optString("host"), d.optInt("port"));
        } else {
            return null;
        }
        return "{\"ok\":true}";
    }

    /** Pairs with a TV by its PIN; the JSON answer says what went wrong (pin, closed, unreachable). */
    private static String pair(SharedPreferences p, String host, int port, String pin) {
        if (!Devices.HOST.matcher(host).matches() || !pin.matches("[0-9]{4}") || port < 1 || port > 65535) return null;
        try {
            byte[] body = ("{\"pin\":\"" + pin + "\"}").getBytes(StandardCharsets.UTF_8);
            Object[] r = call(host, port, "", "/api/pair", "POST", body, body.length);
            int code = (Integer) r[0];
            if (code == 200) {
                String k = new JSONObject(text((byte[]) r[1], ((byte[]) r[1]).length)).optString("k");
                if (!Devices.KEY.matcher(k).matches()) return "{\"ok\":false,\"error\":\"unreachable\"}";
                String id = Devices.addLink(p, Uri.parse("http://" + host + ":" + port + "/#k=" + k));
                return id == null ? null : "{\"ok\":true,\"id\":" + JSONObject.quote(id) + "}";
            }
            String e = code == 403 ? new JSONObject(text((byte[]) r[1], ((byte[]) r[1]).length)).optString("error") : "";
            if (!e.equals("closed") && !e.equals("locked")) e = code == 403 ? "pin" : "unreachable";
            return "{\"ok\":false,\"error\":\"" + e + "\"}";
        } catch (IOException | JSONException e) {
            return "{\"ok\":false,\"error\":\"unreachable\"}";
        }
    }

    /** Forwards /d/{host:port}/api/... to the saved device and writes its answer (502 if unreachable). */
    static void forward(SharedPreferences p, String path, String method, byte[] body, int length, OutputStream out)
            throws IOException {
        int slash = path.indexOf('/', 3);
        String id = slash > 3 ? path.substring(3, slash) : "";
        try {
            id = java.net.URLDecoder.decode(id, "UTF-8"); // the page may send "host%3Aport"
        } catch (IllegalArgumentException e) {
            id = "";
        }
        String rest = slash > 3 ? path.substring(slash) : "";
        JSONObject d = Devices.byId(p, id);
        String moved = null;
        if (d == null && MOVED.containsKey(id)) {
            moved = MOVED.get(id);
            d = Devices.byId(p, moved);
        }
        boolean allowed = false;
        for (String f : FORWARDED) allowed |= rest.equals(f);
        if (d == null || !allowed || !(method.equals("GET") || method.equals("POST"))) {
            RemoteServer.send(out, 404, "application/json", "{\"error\":\"not found\"}");
            return;
        }
        String host = d.optString("host");
        int port = d.optInt("port");
        Object[] r;
        try {
            r = call(host, port, d.optString("key"), rest, method, body, length);
        } catch (IOException e) {
            // the TV may have got a new address (DHCP after a reboot): look for it with its pairing key
            String found = Finder.find(id, host, port, d.optString("key"), d.optString("did"));
            if (found == null) {
                RemoteServer.send(out, 502, "application/json", "{\"error\":\"unreachable\"}");
                return;
            }
            Devices.move(p, host, port, found);
            moved = found + ":" + port;
            MOVED.put(id, moved);
            MOVED.put(host + ":" + port, moved);
            try {
                r = call(found, port, d.optString("key"), rest, method, body, length);
            } catch (IOException e2) {
                RemoteServer.send(out, 502, "application/json", "{\"error\":\"unreachable\"}", "X-Moved-To: " + moved);
                return;
            }
        }
        RemoteServer.send(out, (Integer) r[0], "application/json", (byte[]) r[1], moved == null ? null : "X-Moved-To: " + moved);
    }

    /** One request to a TV: {status code, body}. */
    private static Object[] call(String host, int port, String key, String rest, String method, byte[] body, int length)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + port + rest)
                .openConnection();
        c.setConnectTimeout(2500);
        // a state request with X-Since is held by the TV until something changes (RemoteServer.WAIT_MS)
        String since = RemoteServer.SINCE.get();
        c.setReadTimeout(since != null && rest.equals("/api/state") ? (int) RemoteServer.WAIT_MS + 10000 : 4000);
        try {
            c.setRequestMethod(method);
            c.setRequestProperty("X-Key", key);
            if (since != null) c.setRequestProperty("X-Since", since);
            if (method.equals("POST")) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body, 0, length);
                }
            }
            int code = c.getResponseCode();
            InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
            byte[] answer = in == null ? new byte[0] : readAll(in);
            return new Object[] {code, answer};
        } finally {
            c.disconnect(); // also on errors: no socket left open until the garbage collector finds it
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = i.read(buf)) > 0) {
                b.write(buf, 0, n);
                if (b.size() > 256 * 1024) throw new IOException("too large");
            }
            return b.toByteArray();
        }
    }

    static String text(byte[] body, int length) {
        return new String(body, 0, length, StandardCharsets.UTF_8);
    }
}

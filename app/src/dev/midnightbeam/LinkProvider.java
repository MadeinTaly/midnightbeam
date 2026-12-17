package dev.midnightbeam;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps the filter settings in step with the RAY launcher when both are installed on this device (local calls between
 * the two apps, no network). Protocol 1: call "get" returns the state, call "set" with the same keys applies it when its
 * "ts" (time of the last change made by the user) is newer than ours. Only the linked app may call.
 */
public class LinkProvider extends ContentProvider {
    private static final String PEER = "dev.raylauncher";
    private static final String PEER_AUTHORITY = "dev.raylauncher.link";
    private static final Object LOCK = new Object();
    // one background thread for every call to the peer; a push already waiting reads the latest values when it runs
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean pushQueued = new AtomicBoolean();

    /** The newer change wins; on equal times nothing moves. */
    static boolean newer(long incoming, long local) {
        return incoming > local;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!PEER.equals(getCallingPackage())) throw new SecurityException("only " + PEER + " may use this link");
        Context c = getContext();
        if ("get".equals(method)) return state(c);
        if (!"set".equals(method)) return null;
        Bundle before = state(c);
        if (extras != null) {
            try {
                store(c, extras);
            } catch (RuntimeException ignored) { // malformed extras from the other app
            }
        }
        return before;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(DimService.PREFS, Context.MODE_PRIVATE);
    }

    private static Bundle state(Context c) {
        SharedPreferences p = prefs(c);
        Bundle b = new Bundle();
        b.putInt("proto", 1);
        b.putInt("red", p.getInt("red", 0));
        b.putInt("bright", p.getInt("bright", 100));
        b.putInt("temp", p.getInt("temp", DimService.DEFAULT_TEMP));
        b.putBoolean("off", p.getBoolean("off", false));
        b.putString("schedule", DimService.scheduleJson(c, p));
        b.putLong("ts", p.getLong("link_ts", 0));
        b.putBoolean("draws", DimAccessibilityService.instance != null || Settings.canDrawOverlays(c));
        return b;
    }

    /**
     * Keeps a newer "set" in the prefs, so a service start refused in the background loses nothing, then hands it to
     * DimService, which applies it on its main thread (the service is started if it is not running).
     */
    private static void store(Context c, Bundle x) {
        long ts = x.getLong("ts");
        SharedPreferences p = prefs(c);
        synchronized (LOCK) {
            if (!newer(ts, Math.max(p.getLong("link_ts", 0), p.getLong("link_pending_ts", 0)))) return;
            JSONObject j = new JSONObject();
            try {
                for (String k : new String[] {"red", "bright", "temp"}) if (x.containsKey(k)) j.put(k, x.getInt(k));
                if (x.containsKey("off")) j.put("off", x.getBoolean("off"));
                if (x.getString("schedule") != null) j.put("schedule", x.getString("schedule"));
            } catch (JSONException ignored) {
            }
            p.edit().putString("link_pending", j.toString()).putLong("link_pending_ts", ts).apply();
        }
        DimService s = DimService.instance;
        if (s != null) {
            s.postLink();
            return;
        }
        try {
            Compat.startForegroundService(c, new Intent(c, DimService.class));
        } catch (RuntimeException ignored) { // started from the background: the system may refuse; the prefs hold it
        }
    }

    /** Sends our state to the linked app, off the main thread; quick changes in a row become one call. */
    static void push(Context c) {
        if (pushQueued.compareAndSet(false, true)) IO.execute(new Job(c.getApplicationContext(), false));
    }

    /** At service start: the newer side wins; on equal times this app keeps its values (the other one adopts them). */
    static void sync(Context c) {
        IO.execute(new Job(c.getApplicationContext(), true));
    }

    private static Bundle callPeer(Context c, String method, Bundle extras) {
        return c.getContentResolver().call(Uri.parse("content://" + PEER_AUTHORITY), method, null, extras);
    }

    static final class Job implements Runnable {
        private final Context context;
        private final boolean sync;

        Job(Context context, boolean sync) {
            this.context = context;
            this.sync = sync;
        }

        @Override
        public void run() {
            if (!sync) pushQueued.set(false);
            try {
                Bundle mine = state(context);
                if (!sync) {
                    callPeer(context, "set", mine);
                    return;
                }
                Bundle theirs = callPeer(context, "get", null);
                if (theirs == null) return;
                long their = theirs.getLong("ts"), our = mine.getLong("ts");
                if (newer(their, our)) store(context, theirs);
                else if (newer(our, their)) callPeer(context, "set", mine);
            } catch (RuntimeException ignored) { // the other app is missing, too old for the link, or refuses us: no link
            }
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

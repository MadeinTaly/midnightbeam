package dev.midnightbeam;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;

/** Only lends its window to DimService, so the overlay can be drawn as an accessibility overlay. */
public class DimAccessibilityService extends AccessibilityService {
    static volatile DimAccessibilityService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Dbg.on(this);
        Dbg.log("accessibility", "connected");
        refresh();
        LinkProvider.push(this);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        Dbg.log("accessibility", "disconnected");
        LinkProvider.push(this);
        DimService dim = DimService.instance; // same process: a service start from the background fails on Android 15+
        if (dim != null) dim.refreshOverlay();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void refresh() {
        try {
            Compat.startForegroundService(this, new Intent(this, DimService.class).putExtra("refresh", true));
        } catch (RuntimeException ignored) { // started from the background: the system may refuse
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}

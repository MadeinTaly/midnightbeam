package dev.midnightbeam;

import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.content.res.Configuration;
import android.os.Build;

import java.util.Locale;

/** API 26 calls reached by reflection, because the build uses the API 23 android.jar. */
final class Compat {
    private Compat() {
    }

    /** Installed from an F-Droid client: that build is signed by F-Droid, so phones should get it there too. */
    static boolean fromFdroid(Context context) {
        String i = null;
        try {
            i = context.getPackageManager().getInstallerPackageName(context.getPackageName());
        } catch (RuntimeException ignored) {
        }
        return i != null && (i.startsWith("org.fdroid.") || i.equals("com.looker.droidify") || i.equals("com.machiav3lli.fdroid"));
    }

    /** Where phones download the app: the same source as this copy (F-Droid page or latest GitHub APK). */
    static String appUrl(Context context) {
        return fromFdroid(context) ? "https://f-droid.org/packages/dev.midnightbeam/"
                : "https://github.com/MadeinTaly/midnightbeam/releases/latest/download/midnightbeam.apk";
    }

    static void startForegroundService(Context context, Intent intent) {
        try {
            Context.class.getMethod("startForegroundService", Intent.class).invoke(context, intent);
        } catch (java.lang.reflect.InvocationTargetException e) {
            // framework refusals (ForegroundServiceStartNotAllowedException, "not allowed to start service")
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            throw new IllegalStateException(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Touches pass through overlays with window alpha up to this value (Android 12+). */
    static float maxObscuringOpacity(Context context) {
        try {
            Object im = context.getSystemService(Context.INPUT_SERVICE);
            return ((Float) im.getClass().getMethod("getMaximumObscuringOpacityForTouch").invoke(im)).floatValue();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0.8f;
        }
    }

    /** Lets the overlay cover the display cutout too (status bar band on notched phones), API 28+. */
    static void coverCutout(android.view.WindowManager.LayoutParams lp) {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            // LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS (API 30) or SHORT_EDGES (API 28)
            lp.getClass().getField("layoutInDisplayCutoutMode").setInt(lp, Build.VERSION.SDK_INT >= 30 ? 3 : 1);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    static Intent accessibilitySettings() {
        return new Intent("android.settings.ACCESSIBILITY_SETTINGS");
    }

    /**
     * Turns on the accessibility service by itself when the app holds WRITE_SECURE_SETTINGS (granted once with
     * adb shell pm grant dev.midnightbeam android.permission.WRITE_SECURE_SETTINGS). Returns false when it cannot:
     * the caller then opens the Accessibility settings.
     */
    static boolean enableAccessibility(Context context) {
        if (context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        try {
            String me = context.getPackageName() + "/" + DimAccessibilityService.class.getName();
            String list = Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
            if (list == null || list.isEmpty()) list = me;
            else if (!(":" + list + ":").contains(":" + me + ":")) list = list + ":" + me;
            Settings.Secure.putString(context.getContentResolver(), "enabled_accessibility_services", list);
            Settings.Secure.putInt(context.getContentResolver(), "accessibility_enabled", 1);
            return true;
        } catch (RuntimeException e) { // SecurityException, or a settings provider refusing the write
            return false;
        }
    }

    /** Enables the service by itself if allowed, else opens the Accessibility settings. */
    static void enableOrOpenAccessibility(Context context) {
        if (enableAccessibility(context)) return;
        try {
            context.startActivity(accessibilitySettings().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException ignored) {
        }
    }

    static boolean needsAccessibilityHint() {
        return Build.VERSION.SDK_INT >= 31 && DimAccessibilityService.instance == null;
    }

    /**
     * Rough kind of this device for the phone app's icons: "projector", "tv", "tablet" or "phone". A TV box counts as
     * a projector when its build names or an installed package say so (projector firmwares ship a projector service).
     */
    static String deviceType(Context context) {
        if (deviceType == null) deviceType = computeDeviceType(context);
        return deviceType;
    }

    private static volatile String deviceType;

    private static String computeDeviceType(Context context) {
        if (isTv(context)) {
            String id = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL + " " + Build.PRODUCT + " " + Build.DEVICE)
                    .toLowerCase(Locale.ROOT);
            if (id.contains("proj")) return "projector";
            try {
                for (ApplicationInfo a : context.getPackageManager().getInstalledApplications(0)) {
                    if (a.packageName.toLowerCase(Locale.ROOT).contains("projector")) return "projector";
                }
            } catch (RuntimeException ignored) {
            }
            return "tv";
        }
        return context.getResources().getConfiguration().smallestScreenWidthDp >= 600 ? "tablet" : "phone";
    }

    static boolean isTv(Context context) {
        UiModeManager ui = (UiModeManager) context.getSystemService(Context.UI_MODE_SERVICE);
        return (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || context.getPackageManager().hasSystemFeature("android.software.leanback");
    }
}

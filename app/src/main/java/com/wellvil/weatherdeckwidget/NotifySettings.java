package com.wellvil.weatherdeckwidget;

import android.content.Context;
import android.content.SharedPreferences;

/** 定期通知 (定時通知＋雨接近アラート) の設定。 */
public final class NotifySettings {

    private static final String PREFS = "notify_settings";

    public static final String KEY_MORNING_ON = "morning_on";
    public static final String KEY_MORNING_HOUR = "morning_hour";
    public static final String KEY_MORNING_MIN = "morning_min";
    public static final String KEY_EVENING_ON = "evening_on";
    public static final String KEY_EVENING_HOUR = "evening_hour";
    public static final String KEY_EVENING_MIN = "evening_min";
    public static final String KEY_RAIN_ON = "rain_on";
    public static final String KEY_LAST_RAIN_ALERT_MS = "last_rain_alert_ms";
    public static final String KEY_LAST_RAIN_TARGET = "last_rain_target";

    // 既定値: 朝 7:00 ON / 夕 19:00 ON / 雨アラート ON
    public static final boolean DEFAULT_MORNING_ON = true;
    public static final int DEFAULT_MORNING_HOUR = 7;
    public static final int DEFAULT_MORNING_MIN = 0;
    public static final boolean DEFAULT_EVENING_ON = true;
    public static final int DEFAULT_EVENING_HOUR = 19;
    public static final int DEFAULT_EVENING_MIN = 0;
    public static final boolean DEFAULT_RAIN_ON = true;

    private NotifySettings() {}

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean morningOn(Context ctx) {
        return prefs(ctx).getBoolean(KEY_MORNING_ON, DEFAULT_MORNING_ON);
    }

    public static int morningHour(Context ctx) {
        return prefs(ctx).getInt(KEY_MORNING_HOUR, DEFAULT_MORNING_HOUR);
    }

    public static int morningMin(Context ctx) {
        return prefs(ctx).getInt(KEY_MORNING_MIN, DEFAULT_MORNING_MIN);
    }

    public static boolean eveningOn(Context ctx) {
        return prefs(ctx).getBoolean(KEY_EVENING_ON, DEFAULT_EVENING_ON);
    }

    public static int eveningHour(Context ctx) {
        return prefs(ctx).getInt(KEY_EVENING_HOUR, DEFAULT_EVENING_HOUR);
    }

    public static int eveningMin(Context ctx) {
        return prefs(ctx).getInt(KEY_EVENING_MIN, DEFAULT_EVENING_MIN);
    }

    public static boolean rainOn(Context ctx) {
        return prefs(ctx).getBoolean(KEY_RAIN_ON, DEFAULT_RAIN_ON);
    }

    public static void saveMorning(Context ctx, boolean on, int hour, int min) {
        prefs(ctx).edit()
                .putBoolean(KEY_MORNING_ON, on)
                .putInt(KEY_MORNING_HOUR, hour)
                .putInt(KEY_MORNING_MIN, min)
                .apply();
    }

    public static void saveEvening(Context ctx, boolean on, int hour, int min) {
        prefs(ctx).edit()
                .putBoolean(KEY_EVENING_ON, on)
                .putInt(KEY_EVENING_HOUR, hour)
                .putInt(KEY_EVENING_MIN, min)
                .apply();
    }

    public static void saveRainOn(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_RAIN_ON, on).apply();
    }

    public static long lastRainAlertMs(Context ctx) {
        return prefs(ctx).getLong(KEY_LAST_RAIN_ALERT_MS, 0);
    }

    public static String lastRainTarget(Context ctx) {
        return prefs(ctx).getString(KEY_LAST_RAIN_TARGET, "");
    }

    public static void saveRainAlert(Context ctx, long whenMs, String target) {
        prefs(ctx).edit()
                .putLong(KEY_LAST_RAIN_ALERT_MS, whenMs)
                .putString(KEY_LAST_RAIN_TARGET, target)
                .apply();
    }
}

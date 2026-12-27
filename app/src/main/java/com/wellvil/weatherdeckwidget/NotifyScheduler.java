package com.wellvil.weatherdeckwidget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Calendar;

/**
 * 定時通知 (朝・夕) と雨チェック (1時間ごとのチェーン)、ウィジェットの
 * 定期更新 (30分ごとのチェーン、v0.3.2) のアラーム登録。
 * 発火ごとにレシーバー側で次回を再登録するチェーン方式。
 * 正確なアラーム許可がある場合は exact、無い場合は AllowWhileIdle の非正確で登録する。
 */
public final class NotifyScheduler {

    public static final String ACTION_MORNING = "com.wellvil.weatherdeckwidget.ACTION_NOTIFY_MORNING";
    public static final String ACTION_EVENING = "com.wellvil.weatherdeckwidget.ACTION_NOTIFY_EVENING";
    public static final String ACTION_RAIN_CHECK = "com.wellvil.weatherdeckwidget.ACTION_RAIN_CHECK";
    public static final String ACTION_WIDGET_REFRESH = "com.wellvil.weatherdeckwidget.ACTION_WIDGET_REFRESH";
    public static final String ACTION_WIDGET_RETRY = "com.wellvil.weatherdeckwidget.ACTION_WIDGET_RETRY";

    private static final int REQ_MORNING = 2001;
    private static final int REQ_EVENING = 2002;
    private static final int REQ_RAIN = 2003;
    private static final int REQ_REFRESH = 2004;
    private static final int REQ_RETRY = 2005;

    public static final long RAIN_INTERVAL_MS = 60L * 60L * 1000L; // 1時間
    public static final long REFRESH_INTERVAL_MS = 30L * 60L * 1000L; // 30分

    /**
     * 取得失敗時のリトライ間隔 (v0.4.4)。起動直後はネットワークがまだ
     * 使えず、接続が復活しても次の30分チェーンまで失敗が放置されていた。
     * 失敗したら短い間隔からリトライし、尽きたら通常の30分チェーンに任せる。
     * 回数は weather_cache の retry_count に数え、成功したらリセットする。
     */
    private static final long[] RETRY_DELAYS_MS = {60_000, 180_000, 300_000, 600_000};
    private static final String KEY_RETRY_COUNT = "retry_count";

    private NotifyScheduler() {}

    /** 設定に応じて各アラームを登録し直す (OFF のものは解除する)。 */
    public static void scheduleAll(Context ctx) {
        scheduleMorning(ctx);
        scheduleEvening(ctx);
        scheduleRainCheck(ctx, 0);
        scheduleWidgetRefresh(ctx, 0);
    }

    /**
     * ウィジェットの定期更新 (v0.3.2)。常時 ON (ウィジェット本体の機能)。
     * ランチャーの updatePeriodMillis が効かない環境 (AI BOX 等) でも、
     * アプリ自身のアラームで30分ごとに最新化するためのチェーン。
     */
    public static void scheduleWidgetRefresh(Context ctx, long delayMs) {
        long at = System.currentTimeMillis() + (delayMs > 0 ? delayMs : REFRESH_INTERVAL_MS);
        schedule(ctx, REQ_REFRESH, ACTION_WIDGET_REFRESH, at, false);
    }

    /** 取得に失敗した時に呼ぶ (v0.4.4)。次のリトライを予約し、回数を数える。 */
    public static void scheduleWidgetRetry(Context ctx) {
        SharedPreferences p = WeatherUpdater.prefs(ctx);
        int count = p.getInt(KEY_RETRY_COUNT, 0);
        if (count >= RETRY_DELAYS_MS.length) return;
        p.edit().putInt(KEY_RETRY_COUNT, count + 1).apply();
        long at = System.currentTimeMillis() + RETRY_DELAYS_MS[count];
        schedule(ctx, REQ_RETRY, ACTION_WIDGET_RETRY, at, false);
    }

    /** 取得に成功した時に呼ぶ (v0.4.4)。リトライを止めて回数をリセットする。 */
    public static void resetWidgetRetry(Context ctx) {
        WeatherUpdater.prefs(ctx).edit().putInt(KEY_RETRY_COUNT, 0).apply();
        cancel(ctx, REQ_RETRY, ACTION_WIDGET_RETRY);
    }

    public static void scheduleMorning(Context ctx) {
        if (!NotifySettings.morningOn(ctx)) {
            cancel(ctx, REQ_MORNING, ACTION_MORNING);
            return;
        }
        long at = nextTimeOfDay(NotifySettings.morningHour(ctx), NotifySettings.morningMin(ctx));
        schedule(ctx, REQ_MORNING, ACTION_MORNING, at, true);
    }

    public static void scheduleEvening(Context ctx) {
        if (!NotifySettings.eveningOn(ctx)) {
            cancel(ctx, REQ_EVENING, ACTION_EVENING);
            return;
        }
        long at = nextTimeOfDay(NotifySettings.eveningHour(ctx), NotifySettings.eveningMin(ctx));
        schedule(ctx, REQ_EVENING, ACTION_EVENING, at, true);
    }

    /** 雨チェック。delayMs<=0 の時は次の整時+数分ではなく「今から1時間後」を起点にする。 */
    public static void scheduleRainCheck(Context ctx, long delayMs) {
        if (!NotifySettings.rainOn(ctx)) {
            cancel(ctx, REQ_RAIN, ACTION_RAIN_CHECK);
            return;
        }
        long at = System.currentTimeMillis() + (delayMs > 0 ? delayMs : RAIN_INTERVAL_MS);
        schedule(ctx, REQ_RAIN, ACTION_RAIN_CHECK, at, false);
    }

    /** 今日の指定時刻が過ぎていたら明日の同時刻を返す。 */
    public static long nextTimeOfDay(int hour, int min) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, min);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return cal.getTimeInMillis();
    }

    /** API31+ で正確なアラームが許可されているか。 */
    public static boolean canExact(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private static void schedule(Context ctx, int req, String action, long atMs, boolean preferExact) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pendingIntent(ctx, req, action);
        try {
            if (preferExact && canExact(ctx)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
            }
        } catch (SecurityException e) {
            // 正確アラーム許可が取り消されていた場合の保険
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
            } catch (Exception ignored) {
            }
        } catch (Exception ignored) {
        }
    }

    private static void cancel(Context ctx, int req, String action) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        try {
            am.cancel(pendingIntent(ctx, req, action));
        } catch (Exception ignored) {
        }
    }

    private static PendingIntent pendingIntent(Context ctx, int req, String action) {
        Intent intent = new Intent(ctx, NotifyReceiver.class);
        intent.setAction(action);
        return PendingIntent.getBroadcast(ctx, req, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}

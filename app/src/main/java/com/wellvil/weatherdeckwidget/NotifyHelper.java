package com.wellvil.weatherdeckwidget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 定期通知のための予報取得と通知表示。
 * 位置は「保存済み座標 (キャッシュ) → 能動測位 → キャッシュ座標」の順で決め、
 * 位置が一度も無い場合は通知を出さない (誤った場所の予報を送らない)。
 */
public final class NotifyHelper {

    public static final String CHANNEL_SCHEDULED = "scheduled_forecast";
    public static final String CHANNEL_RAIN = "rain_alert";

    public static final int ID_MORNING = 3001;
    public static final int ID_EVENING = 3002;
    public static final int ID_RAIN = 3003;
    public static final int ID_TEST = 3004;

    /** キャッシュ座標がこの時間以内ならそのまま使う (それより古ければ能動測位を試みる)。 */
    private static final long COORDS_FRESH_MS = 6L * 60L * 60L * 1000L; // 6時間
    /** 同じ雨エピソードの再通知を抑える間隔。 */
    public static final long RAIN_SUPPRESS_MS = 6L * 60L * 60L * 1000L; // 6時間

    private NotifyHelper() {}

    // ---------- 予報データ ----------

    public static final class HourEntry {
        public String time;   // "2026-12-23T14:00"
        public int code;
        public int pop;       // -1 = 不明
    }

    public static final class DayEntry {
        public int code;
        public double max;
        public double min;
        public int popMax;    // -1 = 不明
    }

    public static final class Forecast {
        public String place;
        public double curTemp;
        public int curCode;
        public final List<HourEntry> nextHours = new ArrayList<>(); // 現在時刻より後の時間別 (最大6)
        public DayEntry today;
        public DayEntry tomorrow;
    }

    // ---------- 位置 ----------

    /**
     * 通知用の座標を決める (ワーカースレッドで呼ぶこと)。
     * @return {lat, lon} または位置が一度も無い場合は null。
     */
    public static double[] resolveCoords(Context ctx) {
        SharedPreferences p = WeatherUpdater.prefs(ctx);
        boolean hasCached = p.contains("lat") && p.contains("lon");
        double cachedLat = hasCached ? p.getFloat("lat", 0) : 0;
        double cachedLon = hasCached ? p.getFloat("lon", 0) : 0;
        long locAt = p.getLong("loc_at", 0);
        if (hasCached && System.currentTimeMillis() - locAt < COORDS_FRESH_MS) {
            return new double[]{cachedLat, cachedLon};
        }
        // 古い／無い場合は能動測位を試みる (上限つき: GPS・ネットワーク各6秒)
        WeatherUpdater.LocationResult r = WeatherUpdater.acquireLocation(ctx);
        if (r.location != null) {
            WeatherUpdater.saveCoords(ctx, r.location);
            return new double[]{r.location.getLatitude(), r.location.getLongitude()};
        }
        if (hasCached) {
            return new double[]{cachedLat, cachedLon};
        }
        return null;
    }

    // ---------- 取得 ----------

    /** Open-Meteo から current/hourly/daily を取得する (ワーカースレッドで呼ぶこと)。失敗時は null。 */
    public static Forecast fetchForecast(Context ctx, double lat, double lon) {
        try {
            String urlStr = "https://api.open-meteo.com/v1/forecast"
                    + "?latitude=" + lat
                    + "&longitude=" + lon
                    + "&current=temperature_2m,relative_humidity_2m,weather_code,is_day,wind_speed_10m,wind_direction_10m"
                    + "&hourly=temperature_2m,weather_code,precipitation_probability,is_day"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                    + "&timezone=auto&forecast_days=3";
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "NexgiaWeatherWidget/0.3 (wellvil)");
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            } finally {
                conn.disconnect();
            }
            JSONObject root = new JSONObject(sb.toString());
            JSONObject cur = root.getJSONObject("current");
            Forecast f = new Forecast();
            f.curTemp = cur.getDouble("temperature_2m");
            f.curCode = cur.getInt("weather_code");
            String place = WeatherUpdater.prefs(ctx).getString("place", "");
            if (place == null || place.isEmpty() || place.startsWith("北緯")) {
                Location loc = new Location("cache");
                loc.setLatitude(lat);
                loc.setLongitude(lon);
                place = WeatherUpdater.resolvePlaceName(ctx, loc);
            }
            f.place = place;

            String curPrefix = cur.getString("time").substring(0, 13);
            JSONObject hourly = root.getJSONObject("hourly");
            JSONArray times = hourly.getJSONArray("time");
            JSONArray codes = hourly.getJSONArray("weather_code");
            JSONArray pops = hourly.optJSONArray("precipitation_probability");
            for (int i = 0; i < times.length() && f.nextHours.size() < 6; i++) {
                String t = times.getString(i);
                if (t.substring(0, 13).compareTo(curPrefix) <= 0) continue;
                HourEntry h = new HourEntry();
                h.time = t;
                h.code = codes.getInt(i);
                h.pop = (pops != null && !pops.isNull(i)) ? pops.getInt(i) : -1;
                f.nextHours.add(h);
            }

            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                f.today = dayAt(daily, 0);
                f.tomorrow = dayAt(daily, 1);
            }
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    private static DayEntry dayAt(JSONObject daily, int idx) {
        try {
            JSONArray codes = daily.getJSONArray("weather_code");
            JSONArray maxs = daily.getJSONArray("temperature_2m_max");
            JSONArray mins = daily.getJSONArray("temperature_2m_min");
            JSONArray pops = daily.optJSONArray("precipitation_probability_max");
            if (idx >= codes.length()) return null;
            DayEntry d = new DayEntry();
            d.code = codes.getInt(idx);
            d.max = maxs.getDouble(idx);
            d.min = mins.getDouble(idx);
            d.popMax = (pops != null && !pops.isNull(idx)) ? pops.getInt(idx) : -1;
            return d;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- 通知文 ----------

    public static boolean isRainCode(int code) {
        WeatherCodes.Cat cat = WeatherCodes.category(code);
        return cat == WeatherCodes.Cat.DRIZZLE || cat == WeatherCodes.Cat.RAIN
                || cat == WeatherCodes.Cat.THUNDER || cat == WeatherCodes.Cat.RAIN_SNOW;
    }

    private static String hoursSummary(Forecast f, int count) {
        StringBuilder sb = new StringBuilder();
        int n = Math.min(count, f.nextHours.size());
        for (int i = 0; i < n; i++) {
            HourEntry h = f.nextHours.get(i);
            if (i > 0) sb.append("、");
            sb.append(h.time.substring(11, 13)).append("時 ")
                    .append(WeatherCodes.label(h.code));
            if (h.pop >= 0) sb.append(" ").append(h.pop).append("%");
        }
        return sb.toString();
    }

    public static String morningBody(Forecast f) {
        StringBuilder sb = new StringBuilder();
        if (f.today != null) {
            sb.append("今日は").append(WeatherCodes.label(f.today.code))
                    .append("、最高 ").append(String.format(Locale.JAPAN, "%.0f", f.today.max))
                    .append("℃ / 最低 ").append(String.format(Locale.JAPAN, "%.0f", f.today.min)).append("℃");
            if (f.today.popMax >= 0) sb.append("（降水確率 最大").append(f.today.popMax).append("%）");
            sb.append("。");
        }
        sb.append("現在 ").append(String.format(Locale.JAPAN, "%.1f", f.curTemp)).append("℃。");
        String hs = hoursSummary(f, 3);
        if (!hs.isEmpty()) sb.append("今後: ").append(hs);
        return sb.toString();
    }

    public static String eveningBody(Forecast f) {
        StringBuilder sb = new StringBuilder();
        String tonight = hoursSummary(f, 3);
        if (!tonight.isEmpty()) sb.append("今夜: ").append(tonight).append("。");
        if (f.tomorrow != null) {
            sb.append("明日は").append(WeatherCodes.label(f.tomorrow.code))
                    .append("、最高 ").append(String.format(Locale.JAPAN, "%.0f", f.tomorrow.max))
                    .append("℃ / 最低 ").append(String.format(Locale.JAPAN, "%.0f", f.tomorrow.min)).append("℃");
            if (f.tomorrow.popMax >= 0) sb.append("（降水確率 最大").append(f.tomorrow.popMax).append("%）");
            sb.append("。");
        }
        return sb.toString();
    }

    // ---------- 通知の実行 ----------

    public static void createChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch1 = new NotificationChannel(CHANNEL_SCHEDULED, "定時天気予報",
                NotificationManager.IMPORTANCE_DEFAULT);
        ch1.setDescription("朝・夕の定時に届く天気予報");
        nm.createNotificationChannel(ch1);
        NotificationChannel ch2 = new NotificationChannel(CHANNEL_RAIN, "雨接近アラート",
                NotificationManager.IMPORTANCE_HIGH);
        ch2.setDescription("今後3時間以内に雨が見込まれる時のお知らせ");
        nm.createNotificationChannel(ch2);
    }

    public static boolean notificationsAllowed(Context ctx) {
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static void showNotification(Context ctx, String channelId, int id, String title, String body) {
        createChannels(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(ctx, channelId)
                : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_launcher_sun)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true);
        try {
            nm.notify(id, b.build());
        } catch (SecurityException ignored) {
        }
    }

    /**
     * 定時通知 (種別: "morning" / "evening" / "test") を1回実行する (ワーカースレッドで呼ぶこと)。
     * @return 通知を出したら true。位置が無い・取得失敗の場合は false。
     */
    public static boolean runScheduledNotification(Context ctx, String kind) {
        double[] coords = resolveCoords(ctx);
        if (coords == null) return false;
        Forecast f = fetchForecast(ctx, coords[0], coords[1]);
        if (f == null) return false;
        if ("evening".equals(kind)) {
            showNotification(ctx, CHANNEL_SCHEDULED, ID_EVENING,
                    "夕方の天気予報（" + f.place + "）", eveningBody(f));
        } else {
            int id = "test".equals(kind) ? ID_TEST : ID_MORNING;
            showNotification(ctx, CHANNEL_SCHEDULED, id,
                    "朝の天気予報（" + f.place + "）", morningBody(f));
        }
        return true;
    }

    /**
     * 雨接近チェックを1回実行する (ワーカースレッドで呼ぶこと)。
     * 今後3時間以内に雨系コードまたは降水確率50%以上があれば、6時間の重複抑制つきで通知する。
     * @return 通知を出したら true。
     */
    public static boolean runRainCheck(Context ctx) {
        double[] coords = resolveCoords(ctx);
        if (coords == null) return false;
        Forecast f = fetchForecast(ctx, coords[0], coords[1]);
        if (f == null) return false;
        HourEntry target = null;
        int n = Math.min(3, f.nextHours.size());
        for (int i = 0; i < n; i++) {
            HourEntry h = f.nextHours.get(i);
            if (isRainCode(h.code) || h.pop >= 50) {
                target = h;
                break;
            }
        }
        if (target == null) return false;
        long now = System.currentTimeMillis();
        if (now - NotifySettings.lastRainAlertMs(ctx) < RAIN_SUPPRESS_MS) {
            return false; // 同じ雨エピソードでの連発を抑える
        }
        String hour = target.time.substring(11, 13);
        StringBuilder body = new StringBuilder();
        body.append(hour).append("時ごろから").append(WeatherCodes.label(target.code)).append("の見込みです");
        if (target.pop >= 0) body.append("（降水確率 ").append(target.pop).append("%）");
        body.append("。外出・洗濯物の取り込みにお気をつけください。");
        showNotification(ctx, CHANNEL_RAIN, ID_RAIN,
                "雨が近づいています（" + f.place + "）", body.toString());
        NotifySettings.saveRainAlert(ctx, now, target.time);
        return true;
    }
}

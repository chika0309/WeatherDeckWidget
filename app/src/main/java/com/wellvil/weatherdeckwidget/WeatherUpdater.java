package com.wellvil.weatherdeckwidget;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.HandlerThread;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 位置取得 → Open-Meteo 取得 → キャッシュ保存 → RemoteViews 描画 (全サイズ共通)。 */
public final class WeatherUpdater {

    public static final String ACTION_UPDATE = "com.wellvil.weatherdeckwidget.ACTION_UPDATE";
    private static final String PREFS = "weather_cache";
    private static final long LOCATION_FRESH_MS = 30L * 60L * 1000L; // 30分以内なら last known を使う

    private WeatherUpdater() {}

    /** ウィジェットのサイズ種別。レイアウトと provider を対応づける。 */
    public enum Kind {
        WIDE(R.layout.widget_layout, R.layout.widget_layout_portrait, WeatherWidgetProvider.class),
        COMPACT(R.layout.widget_layout_compact, 0, CompactWidgetProvider.class),
        MINI(R.layout.widget_layout_mini, 0, MiniWidgetProvider.class),
        WIDE_BIG(R.layout.widget_layout_wide_big, R.layout.widget_layout_wide_big_portrait, WideBigWidgetProvider.class);

        public final int layoutId;
        /** 縦長・正方形寄りの枠に置かれた時に使う縦型レイアウト (0 = 切り替えなし)。 */
        public final int portraitLayoutId;
        public final Class<?> providerClass;

        Kind(int layoutId, int portraitLayoutId, Class<?> providerClass) {
            this.layoutId = layoutId;
            this.portraitLayoutId = portraitLayoutId;
            this.providerClass = providerClass;
        }

        public boolean hasHourly() {
            return this == WIDE || this == WIDE_BIG;
        }
    }

    public enum RenderState { OK, FAILED, NO_LOCATION, FETCHING, STALE_LOCATION }

    // ---------- キャッシュ ----------

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean hasCache(Context ctx) {
        return prefs(ctx).contains("temp");
    }

    /** 取得に成功した座標を保存する (定期通知がバックグラウンドで使う第一候補)。 */
    public static void saveCoords(Context ctx, Location loc) {
        if (loc == null) return;
        prefs(ctx).edit()
                .putFloat("lat", (float) loc.getLatitude())
                .putFloat("lon", (float) loc.getLongitude())
                .putLong("loc_at", System.currentTimeMillis())
                .apply();
    }

    // ---------- 位置取得 ----------

    public static boolean hasLocationPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    public static Location getLastKnownLocation(Context ctx) {
        if (!hasLocationPermission(ctx)) return null;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Exception ignored) {
            }
        }
        return best;
    }

    /** 測位結果。stale=true の場合は古い last known へのフォールバック。 */
    public static final class LocationResult {
        public final Location location;
        public final boolean stale;

        LocationResult(Location location, boolean stale) {
            this.location = location;
            this.stale = stale;
        }
    }

    /**
     * 現在位置を取得する (ワーカースレッドで呼ぶこと)。
     * last known が新しい (30分以内) 場合はそれを使い、無い／古い場合は能動測位する。
     * 能動測位に失敗したら古い last known にフォールバックする (stale=true)。
     */
    public static LocationResult acquireLocation(Context ctx) {
        Location last = getLastKnownLocation(ctx);
        if (last != null && System.currentTimeMillis() - last.getTime() < LOCATION_FRESH_MS) {
            return new LocationResult(last, false);
        }
        Location fresh = requestCurrentLocation(ctx);
        if (fresh != null) return new LocationResult(fresh, false);
        if (last != null) return new LocationResult(last, true);
        return new LocationResult(null, false);
    }

    private static Location requestCurrentLocation(Context ctx) {
        if (!hasLocationPermission(ctx)) return null;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        // GPS → ネットワークの順に試す (各 最大6秒、合計 最大12秒)
        for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (!lm.isProviderEnabled(provider)) continue;
            } catch (Exception e) {
                continue;
            }
            Location l = requestSingle(ctx, lm, provider, 6);
            if (l != null) return l;
        }
        return null;
    }

    private static Location requestSingle(Context ctx, LocationManager lm, String provider, long timeoutSec) {
        final AtomicReference<Location> ref = new AtomicReference<>();
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                lm.getCurrentLocation(provider, null, Executors.newSingleThreadExecutor(),
                        loc -> {
                            if (loc != null) ref.set(loc);
                            latch.countDown();
                        });
            } else {
                HandlerThread ht = new HandlerThread("wx-single-update");
                ht.start();
                LocationListener listener = new LocationListener() {
                    @Override public void onLocationChanged(Location location) {
                        ref.set(location);
                        latch.countDown();
                    }
                    @Override public void onStatusChanged(String p, int s, Bundle e) {}
                    @Override public void onProviderEnabled(String p) {}
                    @Override public void onProviderDisabled(String p) { latch.countDown(); }
                };
                try {
                    lm.requestSingleUpdate(provider, listener, ht.getLooper());
                } catch (Exception e) {
                    ht.quitSafely();
                    return null;
                }
                // latch 後にリスナー解除するため、ここでは ht を保持したまま待つ
                boolean done = latch.await(timeoutSec, TimeUnit.SECONDS);
                try { lm.removeUpdates(listener); } catch (Exception ignored) {}
                ht.quitSafely();
                return done ? ref.get() : null;
            }
            latch.await(timeoutSec, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        return ref.get();
    }

    // ---------- メイン処理 (ワーカースレッドで呼ぶこと) ----------

    public static void refreshAndRenderAll(Context ctx) {
        renderAll(ctx, RenderState.FETCHING);
        LocationResult r = acquireLocation(ctx);
        if (r.location == null) {
            renderAll(ctx, RenderState.NO_LOCATION);
            return;
        }
        boolean ok = fetchAndStore(ctx, r.location);
        if (!ok) {
            // v0.4.4: 起動直後や接続復活直後の失敗を取りこぼさないよう、
            // 短い間隔のリトライを予約しておく (上限あり)
            NotifyScheduler.scheduleWidgetRetry(ctx);
            renderAll(ctx, RenderState.FAILED);
        } else {
            NotifyScheduler.resetWidgetRetry(ctx);
            renderAll(ctx, r.stale ? RenderState.STALE_LOCATION : RenderState.OK);
            // v0.5.1: 天気取得の成功に相乗りしてアップデート確認 (間隔制限つき)
            UpdateChecker.maybeCheckAsync(ctx);
        }
    }

    /**
     * 定期更新用 (v0.3.2、ワーカースレッドで呼ぶこと)。
     * 30分ごとのチェーンアラームから呼ばれる。「取得中」表示は出さず、
     * 座標は通知と同じ解決方法 (キャッシュ優先、古ければ能動測位) を使う。
     * キャッシュ座標を使った場合は loc_at を進めない (fetchAndStore が
     * 現在時刻で上書きするので戻す)。そうしないと座標が永久に古くならない。
     * 失敗時や位置が一度も無い場合は、現在の表示をそのまま保つ。
     */
    public static void refreshBackground(Context ctx) {
        SharedPreferences p = prefs(ctx);
        long locAtBefore = p.getLong("loc_at", 0);
        double[] coords = NotifyHelper.resolveCoords(ctx);
        if (coords == null) return;
        boolean fromCache = p.getLong("loc_at", 0) == locAtBefore;
        Location loc = new Location("periodic");
        loc.setLatitude(coords[0]);
        loc.setLongitude(coords[1]);
        boolean ok = fetchAndStore(ctx, loc);
        if (fromCache) {
            prefs(ctx).edit().putLong("loc_at", locAtBefore).apply();
        }
        if (ok) {
            NotifyScheduler.resetWidgetRetry(ctx);
            renderAll(ctx, RenderState.OK);
            // v0.5.1: 天気取得の成功に相乗りしてアップデート確認 (間隔制限つき)
            UpdateChecker.maybeCheckAsync(ctx);
        } else {
            // v0.4.4: 失敗を次の30分チェーンまで放置せず、リトライを予約する
            NotifyScheduler.scheduleWidgetRetry(ctx);
        }
    }

    /** 設定変更時など、再取得せずに現在のキャッシュと設定で全ウィジェットを再描画する。 */
    public static void rerenderAll(Context ctx) {
        renderAll(ctx, hasCache(ctx) ? RenderState.OK : RenderState.NO_LOCATION);
    }

    /** @return 成功したら true。成功時はキャッシュへ保存する。 */
    public static boolean fetchAndStore(Context ctx, Location loc) {
        try {
            // v0.5.0: 詳細画面用に取得範囲を拡張 (体感温度・気圧、時間ごとの
            // 降水量・風速、7日分の日別に降水量と日の出・日の入りを追加)。
            // ウィジェットが使う項目は従来どおりで、保存形式も前方互換に
            // 末尾へ項目を足すだけにしてある。
            String urlStr = "https://api.open-meteo.com/v1/forecast"
                    + "?latitude=" + loc.getLatitude()
                    + "&longitude=" + loc.getLongitude()
                    + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,is_day,wind_speed_10m,wind_direction_10m,pressure_msl"
                    + "&hourly=temperature_2m,weather_code,precipitation_probability,precipitation,wind_speed_10m,is_day"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,precipitation_sum,sunrise,sunset"
                    + "&timezone=auto&forecast_days=7";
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

            SharedPreferences.Editor e = prefs(ctx).edit();
            e.putFloat("temp", (float) cur.getDouble("temperature_2m"));
            e.putInt("humidity", cur.getInt("relative_humidity_2m"));
            e.putInt("code", cur.getInt("weather_code"));
            e.putInt("is_day", cur.optInt("is_day", 1));
            e.putFloat("wind_speed", (float) cur.getDouble("wind_speed_10m"));
            e.putFloat("wind_dir", (float) cur.getDouble("wind_direction_10m"));
            // v0.5.0: 詳細画面用 (体感温度と気圧)。無い応答では気温と 0 で代替。
            e.putFloat("feels", (float) cur.optDouble("apparent_temperature",
                    cur.getDouble("temperature_2m")));
            e.putFloat("pressure", (float) cur.optDouble("pressure_msl", 0));
            e.putString("place", resolvePlaceName(ctx, loc));
            e.putLong("fetched_at", System.currentTimeMillis());
            e.putFloat("lat", (float) loc.getLatitude());
            e.putFloat("lon", (float) loc.getLongitude());
            e.putLong("loc_at", System.currentTimeMillis());

            // daily を保存する (v0.5.0: 7日分、日付・降水量・日の出/日の入り付き。
            // 形式: yyyy-MM-dd|code|max|min|pop|降水量|日の出|日の入り)
            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                try {
                    JSONArray dTime = daily.getJSONArray("time");
                    JSONArray dCodes = daily.getJSONArray("weather_code");
                    JSONArray dMax = daily.getJSONArray("temperature_2m_max");
                    JSONArray dMin = daily.getJSONArray("temperature_2m_min");
                    JSONArray dPop = daily.optJSONArray("precipitation_probability_max");
                    JSONArray dSum = daily.optJSONArray("precipitation_sum");
                    JSONArray dRise = daily.optJSONArray("sunrise");
                    JSONArray dSet = daily.optJSONArray("sunset");
                    StringBuilder dEnc = new StringBuilder();
                    for (int i = 0; i < dCodes.length(); i++) {
                        int dp = (dPop != null && !dPop.isNull(i)) ? dPop.getInt(i) : -1;
                        String sum = (dSum != null && !dSum.isNull(i))
                                ? String.format(Locale.US, "%.1f", dSum.getDouble(i)) : "";
                        String rise = (dRise != null && !dRise.isNull(i)
                                && dRise.getString(i).length() >= 16)
                                ? dRise.getString(i).substring(11, 16) : "";
                        String set = (dSet != null && !dSet.isNull(i)
                                && dSet.getString(i).length() >= 16)
                                ? dSet.getString(i).substring(11, 16) : "";
                        if (dEnc.length() > 0) dEnc.append(';');
                        dEnc.append(dTime.getString(i)).append('|')
                                .append(dCodes.getInt(i)).append('|')
                                .append(String.format(Locale.US, "%.1f", dMax.getDouble(i))).append('|')
                                .append(String.format(Locale.US, "%.1f", dMin.getDouble(i))).append('|')
                                .append(dp).append('|')
                                .append(sum).append('|')
                                .append(rise).append('|')
                                .append(set);
                    }
                    e.putString("daily", dEnc.toString());
                } catch (Exception ignored) {
                }
            }

            JSONObject hourly = root.getJSONObject("hourly");
            JSONArray times = hourly.getJSONArray("time");
            JSONArray temps = hourly.getJSONArray("temperature_2m");
            JSONArray codes = hourly.getJSONArray("weather_code");
            JSONArray pops = hourly.optJSONArray("precipitation_probability");
            JSONArray days = hourly.optJSONArray("is_day");
            // v0.5.0: 詳細画面用に降水量・風速・日付も末尾へ足す
            // (ウィジェットは先頭5項目だけを読むので影響なし)。
            // 形式: HH|code|temp|pop|isDay|降水量|風速|MM/dd
            JSONArray precips = hourly.optJSONArray("precipitation");
            JSONArray winds = hourly.optJSONArray("wind_speed_10m");
            String curHourPrefix = cur.getString("time").substring(0, 13);
            StringBuilder enc = new StringBuilder();
            int count = 0;
            // v0.5.0: 保存は次の24時間分 (ウィジェット表示は先頭6件)
            for (int i = 0; i < times.length() && count < 24; i++) {
                String t = times.getString(i);
                if (t.substring(0, 13).compareTo(curHourPrefix) <= 0) continue;
                int pop = (pops != null && !pops.isNull(i)) ? pops.getInt(i) : -1;
                int isDay = (days != null && !days.isNull(i)) ? days.getInt(i) : 1;
                String precip = (precips != null && !precips.isNull(i))
                        ? String.format(Locale.US, "%.1f", precips.getDouble(i)) : "";
                String wind = (winds != null && !winds.isNull(i))
                        ? String.format(Locale.US, "%.0f", winds.getDouble(i)) : "";
                if (enc.length() > 0) enc.append(';');
                enc.append(t.substring(11, 13)).append('|')
                        .append(codes.getInt(i)).append('|')
                        .append(String.format(Locale.US, "%.1f", temps.getDouble(i))).append('|')
                        .append(pop).append('|').append(isDay).append('|')
                        .append(precip).append('|')
                        .append(wind).append('|')
                        .append(t.substring(5, 7)).append('/').append(t.substring(8, 10));
                count++;
            }
            e.putString("hourly", enc.toString());
            e.apply();
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    public static String resolvePlaceName(Context ctx, Location loc) {
        try {
            Geocoder geocoder = new Geocoder(ctx, Locale.JAPAN);
            List<Address> list = geocoder.getFromLocation(loc.getLatitude(), loc.getLongitude(), 1);
            if (list != null && !list.isEmpty()) {
                Address a = list.get(0);
                String locality = a.getLocality();
                if (locality != null && !locality.isEmpty()) return locality;
                if (a.getSubAdminArea() != null) return a.getSubAdminArea();
                if (a.getAdminArea() != null) return a.getAdminArea();
            }
        } catch (Exception ignored) {
        }
        return String.format(Locale.JAPAN, "北緯%.2f 東経%.2f", loc.getLatitude(), loc.getLongitude());
    }

    // ---------- 描画 ----------

    public static void renderAll(Context ctx, RenderState state) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        for (Kind kind : Kind.values()) {
            ComponentName comp = new ComponentName(ctx, kind.providerClass);
            int[] ids = mgr.getAppWidgetIds(comp);
            for (int id : ids) {
                mgr.updateAppWidget(id, buildViews(ctx, state, kind, id));
            }
        }
    }

    public static void renderKind(Context ctx, RenderState state, Kind kind) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        ComponentName comp = new ComponentName(ctx, kind.providerClass);
        int[] ids = mgr.getAppWidgetIds(comp);
        for (int id : ids) {
            mgr.updateAppWidget(id, buildViews(ctx, state, kind, id));
        }
    }

    public static RemoteViews buildViews(Context ctx, RenderState state, Kind kind) {
        return buildViews(ctx, state, kind, AppWidgetManager.INVALID_APPWIDGET_ID);
    }

    /**
     * 縦型レイアウトへの切り替え判定 (v0.3.1)。
     * ワイド系で、そのウィジェット実寸 (AppWidgetOptions の minWidth/minHeight) の
     * 高さが幅の約0.85以上 (縦長・正方形寄り) なら縦型レイアウトを使う。
     * 通常の横長 (車載想定) では従来レイアウトのまま。
     */
    static boolean isPortraitFrame(Context ctx, Kind kind, int appWidgetId) {
        if (kind.portraitLayoutId == 0 || appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return false;
        }
        try {
            Bundle opts = AppWidgetManager.getInstance(ctx).getAppWidgetOptions(appWidgetId);
            if (opts == null) return false;
            int minW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int minH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            return minW > 0 && minH >= minW * 0.85;
        } catch (Exception e) {
            return false;
        }
    }

    public static RemoteViews buildViews(Context ctx, RenderState state, Kind kind, int appWidgetId) {
        boolean portrait = isPortraitFrame(ctx, kind, appWidgetId);
        RemoteViews views = new RemoteViews(ctx.getPackageName(),
                portrait ? kind.portraitLayoutId : kind.layoutId);
        SharedPreferences p = prefs(ctx);
        boolean cached = hasCache(ctx);
        float scale = WidgetSettings.textScale(ctx);
        int bgAlpha = WidgetSettings.pctToAlpha(WidgetSettings.bgAlphaPct(ctx));
        int watermarkAlpha = WidgetSettings.pctToAlpha(WidgetSettings.watermarkPct(ctx));
        int panelColor = Color.argb(WidgetSettings.pctToAlpha(WidgetSettings.panelPct(ctx)), 0, 0, 0);
        boolean fetching = state == RenderState.FETCHING;
        int iconStyle = WidgetSettings.iconStyle(ctx);

        // クリック割当 (v0.5.0): 本体=詳細画面 / ⚙=設定 / ↻=その場で再取得
        setClickToDetail(ctx, views);
        if (kind != Kind.MINI) {
            setClickToSettings(ctx, views);
            // v0.5.1: 新しい版がある間は ⚙ を金色にして知らせる (通知の代わり)
            views.setTextColor(R.id.btn_settings,
                    UpdateChecker.hasUpdate(ctx) ? 0xFFFFC107 : 0xFFFFFFFF);
        }
        setClickToRefresh(ctx, views, kind);
        views.setTextViewText(R.id.btn_refresh, fetching ? "…" : "↻");

        if (!cached) {
            WeatherCodes.Cat cat = WeatherCodes.Cat.CLOUD;
            views.setInt(R.id.widget_root, "setBackgroundColor",
                    withAlpha(WeatherCodes.backgroundColor(cat, true), bgAlpha));
            views.setImageViewBitmap(R.id.img_main, IconDrawer.draw(cat, true, 240, 255, iconStyle));
            views.setImageViewBitmap(R.id.img_watermark, IconDrawer.draw(cat, true, 500, watermarkAlpha, iconStyle));
            applyPanel(views, kind, panelColor);
            String condText, detailText;
            if (state == RenderState.NO_LOCATION) {
                condText = "位置情報が必要です";
                detailText = "詳細画面の案内に従って、位置情報を許可してください";
                views.setTextViewText(R.id.tv_place, "位置未取得");
                views.setTextViewText(R.id.tv_status, "本体タップで詳細 ／ ↻で再取得");
            } else if (fetching) {
                condText = "取得中…";
                detailText = "現在位置と天気を取得しています";
                views.setTextViewText(R.id.tv_place, "取得中");
                views.setTextViewText(R.id.tv_status, "取得中…");
            } else {
                condText = "天気を取得できませんでした";
                detailText = "↻ボタンで再取得してください";
                views.setTextViewText(R.id.tv_place, "取得失敗");
                views.setTextViewText(R.id.tv_status, "↻で再取得 ／ 本体タップで詳細");
            }
            views.setTextViewText(R.id.tv_condition, condText);
            views.setTextViewText(R.id.tv_detail, detailText);
            applyTextSizes(views, kind, scale, "--℃", condText, detailText);
            views.setTextViewText(R.id.tv_temp, "--℃");
            views.setTextViewText(R.id.tv_updated, "--:-- 更新");
            if (kind.hasHourly()) clearHourly(views);
            return views;
        }

        float temp = p.getFloat("temp", 0);
        int humidity = p.getInt("humidity", 0);
        int code = p.getInt("code", 3);
        boolean isDay = p.getInt("is_day", 1) == 1;
        float windSpeed = p.getFloat("wind_speed", 0);
        float windDir = p.getFloat("wind_dir", 0);
        String place = p.getString("place", "");
        long fetchedAt = p.getLong("fetched_at", 0);
        WeatherCodes.Cat cat = WeatherCodes.category(code);

        views.setInt(R.id.widget_root, "setBackgroundColor",
                withAlpha(WeatherCodes.backgroundColor(cat, isDay), bgAlpha));
        views.setImageViewBitmap(R.id.img_main, IconDrawer.draw(cat, isDay, 240, 255, iconStyle));
        views.setImageViewBitmap(R.id.img_watermark, IconDrawer.draw(cat, isDay, 500, watermarkAlpha, iconStyle));
        applyPanel(views, kind, panelColor);
        String tempText = String.format(Locale.JAPAN, "%.1f℃", temp);
        String condText = WeatherCodes.label(code);
        // 単位は数値に付ける (v0.3.1: "3.8 m/s" だと改行で割れるため "3.8m/s" に変更)
        String detailText = String.format(Locale.JAPAN, "湿度 %d%%　風 %s %.1fm/s %s",
                humidity, WeatherCodes.windDirName(windDir), windSpeed, WeatherCodes.windArrow(windDir));
        views.setTextViewText(R.id.tv_place, place);
        views.setTextViewText(R.id.tv_temp, tempText);
        views.setTextViewText(R.id.tv_condition, condText);
        views.setTextViewText(R.id.tv_detail, detailText);
        applyTextSizes(views, kind, scale, tempText, condText, detailText);

        String hhmm = new SimpleDateFormat("HH:mm", Locale.JAPAN).format(new Date(fetchedAt));
        views.setTextViewText(R.id.tv_updated, hhmm + " 更新");
        if (fetching) {
            views.setTextViewText(R.id.tv_status, "取得中…（前回の天気を表示中）");
        } else if (state == RenderState.FAILED) {
            views.setTextViewText(R.id.tv_updated, hhmm + " 時点");
            views.setTextViewText(R.id.tv_status, "取得失敗／" + hhmm + " 時点の天気を表示中 ・ ↻で再取得");
        } else if (state == RenderState.NO_LOCATION) {
            views.setTextViewText(R.id.tv_status, "位置未取得（前回の天気を表示中） ・ ↻で再取得");
        } else if (state == RenderState.STALE_LOCATION) {
            views.setTextViewText(R.id.tv_status, "測位できず前回の位置で取得 ・ ↻で再取得");
        } else {
            views.setTextViewText(R.id.tv_status, kind == Kind.MINI
                    ? "↻で再取得 ／ 本体タップで詳細"
                    : "↻で再取得 ／ 本体タップで詳細 ／ ⚙で設定");
        }

        if (kind.hasHourly()) {
            boolean show = WidgetSettings.showHourly(ctx);
            views.setViewVisibility(R.id.hourly_row, show ? View.VISIBLE : View.GONE);
            if (show) fillHourly(ctx, views, p);
        }
        return views;
    }

    private static int withAlpha(int argb, int alpha) {
        return Color.argb(alpha, Color.red(argb), Color.green(argb), Color.blue(argb));
    }

    /** 文字の帯 (パネル) の濃さを、帯として使う各ビューへ反映する (角丸は失われるが padding はレイアウト側で確保)。 */
    private static void applyPanel(RemoteViews views, Kind kind, int panelColor) {
        views.setInt(R.id.tv_place, "setBackgroundColor", panelColor);
        views.setInt(R.id.tv_updated, "setBackgroundColor", panelColor);
        views.setInt(R.id.band_main, "setBackgroundColor", panelColor);
        if (kind.hasHourly()) {
            views.setInt(R.id.hourly_row, "setBackgroundColor", panelColor);
        }
    }

    /**
     * 気温文字列の長さに応じた縮小係数 (v0.3.1)。
     * "9.5℃" (4文字) は等倍、"12.4℃" (5文字) は 0.82、"-12.5℃" (6文字) は 0.70、
     * それ以上は 0.60。二桁気温で天気文が折り返す不具合への対策。
     */
    static float tempLenFactor(String s) {
        int n = (s == null) ? 0 : s.length();
        if (n <= 4) return 1.0f;
        if (n == 5) return 0.82f;
        if (n == 6) return 0.70f;
        return 0.60f;
    }

    /** 天気文の長さに応じた縮小係数。"晴れ" は等倍、"晴れ時々曇り" (6文字) は 0.68。 */
    static float condLenFactor(String s) {
        int n = (s == null) ? 0 : s.length();
        if (n <= 2) return 1.0f;
        if (n == 3) return 0.92f;
        if (n == 4) return 0.84f;
        if (n == 5) return 0.76f;
        if (n == 6) return 0.68f;
        return 0.60f;
    }

    /**
     * 湿度・風の行の長さに応じた縮小係数 (1行固定と併用)。
     * v0.4.1: ワイド大で「風 北 7.2m/s ↓」でも右端が省略されたため、
     * 閾値を早めて縮小を強めた (3文字の風向ではさらに長くなる)。
     * v0.4.3: AI BOX ではウィジェット幅がスマホより狭く、「湿度 90% 風 北北西
     * 7.6m/s ↓」(20字) でも省略されたため、さらに縮小を強めた。
     */
    static float detailLenFactor(String s) {
        int n = (s == null) ? 0 : s.length();
        if (n <= 15) return 1.0f;
        if (n <= 17) return 0.90f;
        if (n <= 19) return 0.82f;
        if (n <= 21) return 0.75f;
        if (n <= 24) return 0.70f;
        return 0.64f;
    }

    /**
     * 文字サイズ設定 (標準/大/特大) を各テキストへ反映する。基準 sp はレイアウト種別ごとに持つ。
     * 気温・天気文・詳細行には、設定倍率に加えて文字列長に応じた縮小係数を掛ける (v0.3.1)。
     */
    private static void applyTextSizes(RemoteViews views, Kind kind, float scale,
                                       String tempText, String condText, String detailText) {
        // v0.4.1: ワイド (4x2) は高さに余裕がなく、文字サイズを上げると
        // 下部の時間別予報が欠けたため、ワイドでは倍率に上限を設ける。
        // 時間別予報の文字はワイドでは倍率を掛けない (補助情報のため)。
        float mainScale = (kind == Kind.WIDE) ? Math.min(scale, 1.25f) : scale;
        float hourlyScale = (kind == Kind.WIDE) ? 1.0f : scale;
        float tempBase, condBase, detailBase, placeBase, updatedBase, statusBase;
        switch (kind) {
            case COMPACT:
                tempBase = 26f; condBase = 14f; detailBase = 11f; placeBase = 10f; updatedBase = 9f; statusBase = 8f;
                break;
            case MINI:
                tempBase = 32f; condBase = 14f; detailBase = 11f; placeBase = 11f; updatedBase = 9f; statusBase = 8f;
                break;
            case WIDE_BIG:
                tempBase = 50f; condBase = 20f; detailBase = 15f; placeBase = 15f; updatedBase = 12f; statusBase = 11f;
                break;
            default: // WIDE
                tempBase = 38f; condBase = 16f; detailBase = 13f; placeBase = 13f; updatedBase = 10f; statusBase = 9f;
                break;
        }
        views.setTextViewTextSize(R.id.tv_temp, TypedValue.COMPLEX_UNIT_SP,
                tempBase * mainScale * tempLenFactor(tempText));
        views.setTextViewTextSize(R.id.tv_condition, TypedValue.COMPLEX_UNIT_SP,
                condBase * mainScale * condLenFactor(condText));
        views.setTextViewTextSize(R.id.tv_detail, TypedValue.COMPLEX_UNIT_SP,
                detailBase * mainScale * detailLenFactor(detailText));
        views.setTextViewTextSize(R.id.tv_place, TypedValue.COMPLEX_UNIT_SP, placeBase * mainScale);
        views.setTextViewTextSize(R.id.tv_updated, TypedValue.COMPLEX_UNIT_SP, updatedBase * mainScale);
        views.setTextViewTextSize(R.id.tv_status, TypedValue.COMPLEX_UNIT_SP, statusBase * mainScale);
        if (kind.hasHourly()) {
            float hTime = (kind == Kind.WIDE_BIG ? 12f : 10f) * hourlyScale;
            float hTemp = (kind == Kind.WIDE_BIG ? 14f : 11f) * hourlyScale;
            float hPop = (kind == Kind.WIDE_BIG ? 12f : 10f) * hourlyScale;
            int[] timeIds = {R.id.h_time_0, R.id.h_time_1, R.id.h_time_2, R.id.h_time_3, R.id.h_time_4, R.id.h_time_5};
            int[] tempIds = {R.id.h_temp_0, R.id.h_temp_1, R.id.h_temp_2, R.id.h_temp_3, R.id.h_temp_4, R.id.h_temp_5};
            int[] popIds = {R.id.h_pop_0, R.id.h_pop_1, R.id.h_pop_2, R.id.h_pop_3, R.id.h_pop_4, R.id.h_pop_5};
            for (int i = 0; i < 6; i++) {
                views.setTextViewTextSize(timeIds[i], TypedValue.COMPLEX_UNIT_SP, hTime);
                views.setTextViewTextSize(tempIds[i], TypedValue.COMPLEX_UNIT_SP, hTemp);
                views.setTextViewTextSize(popIds[i], TypedValue.COMPLEX_UNIT_SP, hPop);
            }
        }
    }

    private static void fillHourly(Context ctx, RemoteViews views, SharedPreferences p) {
        int[] timeIds = {R.id.h_time_0, R.id.h_time_1, R.id.h_time_2, R.id.h_time_3, R.id.h_time_4, R.id.h_time_5};
        int[] iconIds = {R.id.h_icon_0, R.id.h_icon_1, R.id.h_icon_2, R.id.h_icon_3, R.id.h_icon_4, R.id.h_icon_5};
        int[] tempIds = {R.id.h_temp_0, R.id.h_temp_1, R.id.h_temp_2, R.id.h_temp_3, R.id.h_temp_4, R.id.h_temp_5};
        int[] popIds = {R.id.h_pop_0, R.id.h_pop_1, R.id.h_pop_2, R.id.h_pop_3, R.id.h_pop_4, R.id.h_pop_5};
        String enc = p.getString("hourly", "");
        String[] parts = (enc == null || enc.isEmpty()) ? new String[0] : enc.split(";");
        for (int i = 0; i < 6; i++) {
            if (i < parts.length) {
                String[] f = parts[i].split("\\|");
                if (f.length >= 5) {
                    int hCode = Integer.parseInt(f[1]);
                    boolean hDay = "1".equals(f[4]);
                    views.setTextViewText(timeIds[i], f[0] + "時");
                    views.setImageViewBitmap(iconIds[i],
                            IconDrawer.draw(WeatherCodes.category(hCode), hDay, 72, 255, WidgetSettings.iconStyle(ctx)));
                    views.setTextViewText(tempIds[i], String.format(Locale.JAPAN, "%.0f°", Double.parseDouble(f[2])));
                    int pop = Integer.parseInt(f[3]);
                    views.setTextViewText(popIds[i], pop >= 0 ? pop + "%" : "--%");
                    continue;
                }
            }
            views.setTextViewText(timeIds[i], "--時");
            views.setTextViewText(tempIds[i], "--°");
            views.setTextViewText(popIds[i], "--%");
        }
    }

    private static void clearHourly(RemoteViews views) {
        int[] timeIds = {R.id.h_time_0, R.id.h_time_1, R.id.h_time_2, R.id.h_time_3, R.id.h_time_4, R.id.h_time_5};
        int[] tempIds = {R.id.h_temp_0, R.id.h_temp_1, R.id.h_temp_2, R.id.h_temp_3, R.id.h_temp_4, R.id.h_temp_5};
        int[] popIds = {R.id.h_pop_0, R.id.h_pop_1, R.id.h_pop_2, R.id.h_pop_3, R.id.h_pop_4, R.id.h_pop_5};
        for (int i = 0; i < 6; i++) {
            views.setTextViewText(timeIds[i], "--時");
            views.setTextViewText(tempIds[i], "--°");
            views.setTextViewText(popIds[i], "--%");
        }
    }

    /** ↻ボタン: その provider 宛ての更新ブロードキャスト (能動測位つき再取得)。 */
    private static void setClickToRefresh(Context ctx, RemoteViews views, Kind kind) {
        Intent intent = new Intent(ctx, kind.providerClass);
        intent.setAction(ACTION_UPDATE);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, 100 + kind.ordinal(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_refresh, pi);
    }

    /** 本体タップ: 天気の詳細画面を開く (v0.5.0)。再取得は走らない。 */
    private static void setClickToDetail(Context ctx, RemoteViews views) {
        Intent intent = new Intent(ctx, WeatherDetailActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, pi);
    }

    /** ⚙ボタン: 設定画面 (MainActivity) を開く (v0.5.0)。ミニにはボタン自体が無い。 */
    private static void setClickToSettings(Context ctx, RemoteViews views) {
        Intent intent = new Intent(ctx, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_settings, pi);
    }
}

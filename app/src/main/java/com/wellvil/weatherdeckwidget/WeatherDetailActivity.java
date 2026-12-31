package com.wellvil.weatherdeckwidget;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 天気の詳細画面 (v0.5.0)。
 * ウィジェットの本体タップで開く。現在の天気の詳細 (体感温度・気圧まで)、
 * これから24時間の時間ごと予報、7日間の日別予報を、保存済みキャッシュ
 * からそのまま表示する。データが10分以上古ければ、開いた時点で裏側で
 * 取り直して表示を差し替える (ウィジェット側も一緒に更新される)。
 * 設定はこの画面の「⚙ 設定」か、ウィジェットの ⚙ から MainActivity へ。
 */
public class WeatherDetailActivity extends Activity {

    private static final long STALE_MS = 10L * 60L * 1000L;
    private static final int SUB_COLOR = 0xFFBFD9F2;
    private static final int FAINT_COLOR = 0xFFE8F1FA;

    private View scrollRoot;
    private TextView placeTv, updatedTv, tempTv, condTv, detailTv;
    private ImageView mainIcon;
    private LinearLayout hourlyBox, dailyBox;
    private Button refreshBtn;
    private volatile boolean refreshing = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_weather_detail);
        scrollRoot = findViewById(R.id.detail_scroll);
        placeTv = findViewById(R.id.tv_d_place);
        updatedTv = findViewById(R.id.tv_d_updated);
        tempTv = findViewById(R.id.tv_d_temp);
        condTv = findViewById(R.id.tv_d_condition);
        detailTv = findViewById(R.id.tv_d_current_detail);
        mainIcon = findViewById(R.id.img_d_main);
        hourlyBox = findViewById(R.id.hourly_container);
        dailyBox = findViewById(R.id.daily_container);
        refreshBtn = findViewById(R.id.btn_d_refresh);
        refreshBtn.setOnClickListener(v -> doRefresh());
        findViewById(R.id.btn_d_settings).setOnClickListener(v ->
                startActivity(new Intent(this, MainActivity.class)));
        render();
        refreshIfStale();
    }

    private void refreshIfStale() {
        if (!WeatherUpdater.hasCache(this)) {
            doRefresh();
            return;
        }
        long fetchedAt = WeatherUpdater.prefs(this).getLong("fetched_at", 0);
        if (System.currentTimeMillis() - fetchedAt >= STALE_MS) doRefresh();
    }

    private void doRefresh() {
        if (refreshing) return;
        refreshing = true;
        refreshBtn.setEnabled(false);
        refreshBtn.setText("更新中…");
        new Thread(() -> {
            WeatherUpdater.refreshAndRenderAll(getApplicationContext());
            runOnUiThread(() -> {
                refreshing = false;
                refreshBtn.setEnabled(true);
                refreshBtn.setText("↻ 更新");
                render();
            });
        }, "detail-refresh").start();
    }

    private void render() {
        SharedPreferences p = WeatherUpdater.prefs(this);
        int iconStyle = WidgetSettings.iconStyle(this);
        if (!WeatherUpdater.hasCache(this)) {
            placeTv.setText("天気の詳細");
            updatedTv.setText("");
            tempTv.setText("--℃");
            condTv.setText("データがありません");
            detailTv.setText("まだ天気データがありません。\n"
                    + "「⚙ 設定」から位置情報を許可して、しばらく待つか「↻ 更新」を押してください。");
            mainIcon.setImageBitmap(IconDrawer.draw(WeatherCodes.Cat.CLOUD, true, 240, 255, iconStyle));
            hourlyBox.removeAllViews();
            dailyBox.removeAllViews();
            return;
        }
        float temp = p.getFloat("temp", 0);
        float feels = p.getFloat("feels", temp);
        int humidity = p.getInt("humidity", 0);
        int code = p.getInt("code", 3);
        boolean isDay = p.getInt("is_day", 1) == 1;
        float windSpeed = p.getFloat("wind_speed", 0);
        float windDir = p.getFloat("wind_dir", 0);
        float pressure = p.getFloat("pressure", 0);
        String place = p.getString("place", "");
        long fetchedAt = p.getLong("fetched_at", 0);
        WeatherCodes.Cat cat = WeatherCodes.category(code);

        scrollRoot.setBackgroundColor(WeatherCodes.backgroundColor(cat, isDay));
        placeTv.setText(place == null || place.isEmpty() ? "現在地" : place);
        updatedTv.setText(new SimpleDateFormat("M/d HH:mm", Locale.JAPAN)
                .format(new Date(fetchedAt)) + " 更新");
        mainIcon.setImageBitmap(IconDrawer.draw(cat, isDay, 240, 255, iconStyle));
        tempTv.setText(String.format(Locale.JAPAN, "%.1f℃", temp));
        condTv.setText(WeatherCodes.label(code));
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.JAPAN, "体感温度 %.1f℃　湿度 %d%%", feels, humidity));
        sb.append(String.format(Locale.JAPAN, "\n風 %s %.1fm/s %s",
                WeatherCodes.windDirName(windDir), windSpeed, WeatherCodes.windArrow(windDir)));
        if (pressure > 0) {
            sb.append(String.format(Locale.JAPAN, "\n気圧 %.0fhPa", pressure));
        }
        detailTv.setText(sb.toString());
        buildHourly(p, iconStyle);
        buildDaily(p, iconStyle);
    }

    // ---------- 時間ごと (次の24時間) ----------

    private void buildHourly(SharedPreferences p, int iconStyle) {
        hourlyBox.removeAllViews();
        String enc = p.getString("hourly", "");
        if (enc == null || enc.isEmpty()) {
            hourlyBox.addView(simpleText("時間ごとの予報はまだありません", 15, FAINT_COLOR));
            return;
        }
        String todayMd = mdString(0);
        String tomorrowMd = mdString(1);
        String lastDate = "";
        for (String part : enc.split(";")) {
            String[] f = part.split("\\|");
            if (f.length < 5) continue;
            // 日付が変わる区切りには日付見出しを出す (v0.5.0 の新形式のみ)
            if (f.length >= 8 && !f[7].isEmpty() && !f[7].equals(lastDate)) {
                lastDate = f[7];
                String label = f[7].equals(todayMd) ? "今日 " + f[7]
                        : f[7].equals(tomorrowMd) ? "明日 " + f[7] : f[7];
                TextView head = simpleText(label, 15, FAINT_COLOR);
                ((LinearLayout.LayoutParams) head.getLayoutParams()).topMargin = dp(8);
                hourlyBox.addView(head);
            }
            int hCode, pop;
            boolean hDay;
            double hTemp;
            try {
                hCode = Integer.parseInt(f[1]);
                hTemp = Double.parseDouble(f[2]);
                pop = Integer.parseInt(f[3]);
                hDay = "1".equals(f[4]);
            } catch (NumberFormatException e) {
                continue;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(5), 0, dp(5));

            TextView time = simpleText(f[0] + "時", 17, Color.WHITE);
            time.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(time, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));

            ImageView icon = new ImageView(this);
            icon.setImageBitmap(IconDrawer.draw(WeatherCodes.category(hCode), hDay, 96, 255, iconStyle));
            row.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

            TextView t = simpleText(String.format(Locale.JAPAN, "%.0f°", hTemp), 18, Color.WHITE);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.leftMargin = dp(8);
            row.addView(t, tLp);

            row.addView(simpleText(pop >= 0 ? "☂ " + pop + "%" : "☂ --%", 16, SUB_COLOR),
                    new LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT));

            String precip = (f.length >= 6 && !f[5].isEmpty()) ? f[5] + "mm" : "--mm";
            row.addView(simpleText(precip, 16, Color.WHITE),
                    new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT));

            if (f.length >= 7 && !f[6].isEmpty()) {
                row.addView(simpleText("風 " + f[6] + "m/s", 16, Color.WHITE),
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            hourlyBox.addView(row);
        }
    }

    // ---------- 日別 (7日間) ----------

    private void buildDaily(SharedPreferences p, int iconStyle) {
        dailyBox.removeAllViews();
        String enc = p.getString("daily", "");
        if (enc == null || enc.isEmpty()) {
            dailyBox.addView(simpleText("日ごとの予報はまだありません", 15, FAINT_COLOR));
            return;
        }
        String[] parts = enc.split(";");
        for (int i = 0; i < parts.length; i++) {
            String[] f = parts[i].split("\\|");
            int code;
            double max, min;
            int pop = -1;
            String dateLabel, precip = "", rise = "", set = "";
            try {
                if (f.length >= 8) {
                    // 新形式: yyyy-MM-dd|code|max|min|pop|降水量|日の出|日の入り
                    dateLabel = dailyDateLabel(f[0], i);
                    code = Integer.parseInt(f[1]);
                    max = Double.parseDouble(f[2]);
                    min = Double.parseDouble(f[3]);
                    pop = Integer.parseInt(f[4]);
                    precip = f[5];
                    rise = f[6];
                    set = f[7];
                } else if (f.length >= 4) {
                    // 旧形式 (v0.4.x のキャッシュ): code|max|min|pop、日付は今日+i日で補う
                    dateLabel = dailyDateLabel(null, i);
                    code = Integer.parseInt(f[0]);
                    max = Double.parseDouble(f[1]);
                    min = Double.parseDouble(f[2]);
                    pop = Integer.parseInt(f[3]);
                } else {
                    continue;
                }
            } catch (NumberFormatException e) {
                continue;
            }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(0, dp(7), 0, dp(7));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView date = simpleText(dateLabel, 17, Color.WHITE);
            date.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(date, new LinearLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT));
            ImageView icon = new ImageView(this);
            icon.setImageBitmap(IconDrawer.draw(WeatherCodes.category(code), true, 96, 255, iconStyle));
            row.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
            TextView temps = simpleText(String.format(Locale.JAPAN, "最高 %.0f°　最低 %.0f°", max, min),
                    18, Color.WHITE);
            temps.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(8);
            row.addView(temps, lp);
            box.addView(row);

            StringBuilder sub = new StringBuilder();
            if (pop >= 0) sub.append("降水確率 ").append(pop).append("%");
            if (!precip.isEmpty()) {
                if (sub.length() > 0) sub.append("　");
                sub.append("降水量 ").append(precip).append("mm");
            }
            if (!rise.isEmpty()) {
                if (sub.length() > 0) sub.append("　");
                sub.append("日の出 ").append(rise);
            }
            if (!set.isEmpty()) {
                if (sub.length() > 0) sub.append("　");
                sub.append("日の入り ").append(set);
            }
            if (sub.length() > 0) {
                TextView subTv = simpleText(sub.toString(), 15, FAINT_COLOR);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sLp.leftMargin = dp(104);
                box.addView(subTv, sLp);
            }
            dailyBox.addView(box);
        }
    }

    // ---------- 小物 ----------

    private TextView simpleText(String text, int sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 今日から offset 日後の "MM/dd"。 */
    private String mdString(int offset) {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.DAY_OF_MONTH, offset);
        return new SimpleDateFormat("MM/dd", Locale.JAPAN).format(c.getTime());
    }

    /**
     * 日別見出し。"12/31(木)" の形。isoDate が yyyy-MM-dd ならそこから、
     * null なら今日+index 日で作る。
     */
    private String dailyDateLabel(String isoDate, int index) {
        Calendar c = Calendar.getInstance();
        if (isoDate != null && isoDate.length() >= 10) {
            try {
                Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.JAPAN).parse(isoDate);
                if (d != null) c.setTime(d);
            } catch (Exception ignored) {
                c.add(Calendar.DAY_OF_MONTH, index);
            }
        } else {
            c.add(Calendar.DAY_OF_MONTH, index);
        }
        String md = new SimpleDateFormat("M/d", Locale.JAPAN).format(c.getTime());
        String dow = "日月火水木金土".substring(
                c.get(Calendar.DAY_OF_WEEK) - 1, c.get(Calendar.DAY_OF_WEEK));
        return md + "(" + dow + ")";
    }
}

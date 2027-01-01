package com.wellvil.weatherdeckwidget;

import android.Manifest;
import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_LOCATION = 1001;
    private static final int REQ_NOTIFICATION = 1002;
    private TextView tvCurrent;
    private Button btnPermission;

    private TextView tvNotifyPerm, tvExactStatus, tvBatteryStatus;
    private Button btnNotifyPermission, btnMorningTime, btnEveningTime, btnExactAlarm, btnBattery;
    private CheckBox cbMorning, cbEvening, cbRain;
    private boolean bindingNotify = false;

    private TextView tvVersion, tvUpdateStatus, tvUpdateUrl;
    private Button btnCheckUpdate, btnOpenRelease;

    private SeekBar sbBg, sbWatermark, sbPanel;
    private TextView tvBgValue, tvWatermarkValue, tvPanelValue;
    private RadioGroup rgTextSize;
    private Spinner spIconStyle;
    private CheckBox cbHourly;
    private boolean bindingSettings = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        tvCurrent = findViewById(R.id.tv_current);
        btnPermission = findViewById(R.id.btn_permission);
        Button btnUpdate = findViewById(R.id.btn_update);

        btnPermission.setOnClickListener(v -> requestPermissions(
                new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION));
        btnUpdate.setOnClickListener(v -> doUpdate());

        bindUpdateUi();
        UpdateChecker.maybeCheckAsync(this);

        bindSettingsUi();
        bindNotifyUi();
        NotifyHelper.createChannels(this);
        NotifyScheduler.scheduleAll(this);

        refreshUi();
        if (!hasLocationPermission()) {
            tvCurrent.setText("位置情報が未許可です。\n下の「位置情報の許可」ボタンから許可してください。");
        } else {
            doUpdate();
        }
    }

    // ---------- アップデート確認 (v0.5.1、v0.5.3 で失敗表示と照会方式を修正) ----------

    private void bindUpdateUi() {
        tvVersion = findViewById(R.id.tv_version);
        tvVersion.setText("v" + UpdateChecker.currentVersion(this) + " / by wellvil");
        tvUpdateStatus = findViewById(R.id.tv_update_status);
        tvUpdateUrl = findViewById(R.id.tv_update_url);
        btnCheckUpdate = findViewById(R.id.btn_check_update);
        btnOpenRelease = findViewById(R.id.btn_open_release);
        btnCheckUpdate.setOnClickListener(v -> {
            btnCheckUpdate.setEnabled(false);
            btnCheckUpdate.setText("確認中…");
            UpdateChecker.checkNowAsync(this, () -> runOnUiThread(() -> {
                btnCheckUpdate.setEnabled(true);
                btnCheckUpdate.setText("アップデートを確認");
                refreshUpdateUi();
                // v0.5.3: 照会に失敗した時は「最新の状態です」と誤表示しない
                String msg;
                if (UpdateChecker.lastResult(this) == UpdateChecker.RESULT_FAIL) {
                    msg = "確認できませんでした（通信エラー）。時間をおいて再度お試しください";
                } else if (UpdateChecker.hasUpdate(this)) {
                    msg = "新しいバージョン v" + UpdateChecker.latestVersion(this) + " があります";
                } else {
                    msg = "確認しました（最新の状態です）";
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }));
        });
        btnOpenRelease.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(UpdateChecker.latestUrl(this))));
            } catch (Exception e) {
                Toast.makeText(this, "開けるブラウザがありません。下に表示のアドレスを使ってください",
                        Toast.LENGTH_LONG).show();
            }
        });
        refreshUpdateUi();
    }

    private void refreshUpdateUi() {
        if (tvUpdateStatus == null) return;
        String cur = UpdateChecker.currentVersion(this);
        if (UpdateChecker.lastResult(this) == UpdateChecker.RESULT_FAIL) {
            // v0.5.3: 直近の照会が失敗なら、失敗と理由が分かる表示にする
            long at = UpdateChecker.lastFailAt(this) > 0
                    ? UpdateChecker.lastFailAt(this) : UpdateChecker.lastCheckAt(this);
            String when = new SimpleDateFormat("M/d HH:mm", Locale.JAPAN)
                    .format(new Date(at));
            int code = UpdateChecker.lastHttpCode(this);
            tvUpdateStatus.setText("アップデート: 確認できませんでした（" + when + "、"
                    + (code > 0 ? "HTTP " + code : "通信エラー")
                    + "）。時間をおいて「アップデートを確認」を押してください。");
            tvUpdateStatus.setTextColor(0xFFFFFFFF);
        } else if (UpdateChecker.hasUpdate(this)) {
            tvUpdateStatus.setText("新しいバージョン v" + UpdateChecker.latestVersion(this)
                    + " があります（現在の版は v" + cur + "）");
            tvUpdateStatus.setTextColor(0xFFFFC107);
        } else if (UpdateChecker.lastCheckAt(this) > 0) {
            String when = new SimpleDateFormat("M/d HH:mm", Locale.JAPAN)
                    .format(new Date(UpdateChecker.lastCheckAt(this)));
            tvUpdateStatus.setText("アップデート: 最新版です（v" + cur + "、" + when + " 確認）");
            tvUpdateStatus.setTextColor(0xFFFFFFFF);
        } else {
            tvUpdateStatus.setText("アップデート: まだ確認していません");
            tvUpdateStatus.setTextColor(0xFFFFFFFF);
        }
        tvUpdateUrl.setText(UpdateChecker.latestUrl(this));
    }

    // ---------- 見た目設定 ----------

    private void bindSettingsUi() {
        sbBg = findViewById(R.id.sb_bg);
        sbWatermark = findViewById(R.id.sb_watermark);
        sbPanel = findViewById(R.id.sb_panel);
        tvBgValue = findViewById(R.id.tv_bg_value);
        tvWatermarkValue = findViewById(R.id.tv_watermark_value);
        tvPanelValue = findViewById(R.id.tv_panel_value);
        rgTextSize = findViewById(R.id.rg_text_size);
        spIconStyle = findViewById(R.id.sp_icon_style);
        cbHourly = findViewById(R.id.cb_hourly);
        Button btnApply = findViewById(R.id.btn_apply_settings);

        bindingSettings = true;
        sbBg.setProgress(WidgetSettings.bgAlphaPct(this));
        sbWatermark.setProgress(WidgetSettings.watermarkPct(this));
        sbPanel.setProgress(WidgetSettings.panelPct(this));
        int mode = WidgetSettings.textSizeMode(this);
        rgTextSize.check(mode == 1 ? R.id.rb_text_large : mode == 2 ? R.id.rb_text_xlarge
                : mode == 3 ? R.id.rb_text_small : R.id.rb_text_std);
        // 天気アイコンのパターン (v0.5.4 でプルダウン化。項目順 = icon_style の値 0〜3)
        String[] iconNames = {"カラー", "ピクトグラム", "ドット絵", "ソフト3D"};
        ArrayAdapter<String> iconAdapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, iconNames) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                // 閉じた状態は濃色の画面背景に合わせ白文字にする
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(0xFFFFFFFF);
                tv.setTextSize(14f);
                return tv;
            }
        };
        iconAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spIconStyle.setAdapter(iconAdapter);
        spIconStyle.setSelection(WidgetSettings.iconStyle(this));
        cbHourly.setChecked(WidgetSettings.showHourly(this));
        bindingSettings = false;
        updateSettingLabels();

        SeekBar.OnSeekBarChangeListener seekListener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateSettingLabels();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                applySettings(true);
            }
        };
        sbBg.setOnSeekBarChangeListener(seekListener);
        sbWatermark.setOnSeekBarChangeListener(seekListener);
        sbPanel.setOnSeekBarChangeListener(seekListener);

        rgTextSize.setOnCheckedChangeListener((group, checkedId) -> {
            if (!bindingSettings) applySettings(true);
        });
        spIconStyle.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (bindingSettings) return;
                // Spinner は画面表示時にも初回コールバックが来るため、
                // 保存済みの値と同じ選択は「変更なし」として流す
                if (position == WidgetSettings.iconStyle(MainActivity.this)) return;
                applySettings(true);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        cbHourly.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!bindingSettings) applySettings(true);
        });
        btnApply.setOnClickListener(v -> applySettings(true));
    }

    private void updateSettingLabels() {
        tvBgValue.setText("背景の不透明度: " + sbBg.getProgress() + "%（100%＝不透明）");
        tvWatermarkValue.setText("透かしアイコンの濃さ: " + sbWatermark.getProgress() + "%（0%＝透かしなし）");
        tvPanelValue.setText("文字の帯（パネル）の濃さ: " + sbPanel.getProgress() + "%");
    }

    private int currentTextSizeMode() {
        int id = rgTextSize.getCheckedRadioButtonId();
        if (id == R.id.rb_text_large) return 1;
        if (id == R.id.rb_text_xlarge) return 2;
        if (id == R.id.rb_text_small) return 3;
        return 0;
    }

    private int currentIconStyle() {
        // プルダウンの項目順が icon_style の値 0〜3 と一致している
        int pos = spIconStyle.getSelectedItemPosition();
        return (pos >= 0 && pos <= 3) ? pos : 0;
    }

    /** 設定を保存し、設置済みウィジェット全てへ即時再描画する (天気の再取得はしない)。 */
    private void applySettings(boolean toast) {
        WidgetSettings.save(this, sbBg.getProgress(), sbWatermark.getProgress(), sbPanel.getProgress(),
                currentTextSizeMode(), cbHourly.isChecked(), currentIconStyle());
        WeatherUpdater.rerenderAll(this);
        if (toast) {
            Toast.makeText(this, "設定をウィジェットに反映しました", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- 定期通知の設定 ----------

    private void bindNotifyUi() {
        tvNotifyPerm = findViewById(R.id.tv_notify_perm);
        btnNotifyPermission = findViewById(R.id.btn_notify_permission);
        cbMorning = findViewById(R.id.cb_morning);
        btnMorningTime = findViewById(R.id.btn_morning_time);
        cbEvening = findViewById(R.id.cb_evening);
        btnEveningTime = findViewById(R.id.btn_evening_time);
        cbRain = findViewById(R.id.cb_rain);
        Button btnTest = findViewById(R.id.btn_test_notify);
        tvExactStatus = findViewById(R.id.tv_exact_status);
        btnExactAlarm = findViewById(R.id.btn_exact_alarm);
        tvBatteryStatus = findViewById(R.id.tv_battery_status);
        btnBattery = findViewById(R.id.btn_battery);

        bindingNotify = true;
        cbMorning.setChecked(NotifySettings.morningOn(this));
        cbEvening.setChecked(NotifySettings.eveningOn(this));
        cbRain.setChecked(NotifySettings.rainOn(this));
        bindingNotify = false;
        updateNotifyLabels();

        cbMorning.setOnCheckedChangeListener((v, checked) -> {
            if (bindingNotify) return;
            NotifySettings.saveMorning(this, checked,
                    NotifySettings.morningHour(this), NotifySettings.morningMin(this));
            NotifyScheduler.scheduleMorning(this);
            Toast.makeText(this, checked ? "朝の定時通知をONにしました" : "朝の定時通知をOFFにしました",
                    Toast.LENGTH_SHORT).show();
        });
        cbEvening.setOnCheckedChangeListener((v, checked) -> {
            if (bindingNotify) return;
            NotifySettings.saveEvening(this, checked,
                    NotifySettings.eveningHour(this), NotifySettings.eveningMin(this));
            NotifyScheduler.scheduleEvening(this);
            Toast.makeText(this, checked ? "夕方の定時通知をONにしました" : "夕方の定時通知をOFFにしました",
                    Toast.LENGTH_SHORT).show();
        });
        cbRain.setOnCheckedChangeListener((v, checked) -> {
            if (bindingNotify) return;
            NotifySettings.saveRainOn(this, checked);
            NotifyScheduler.scheduleRainCheck(this, 0);
            Toast.makeText(this, checked ? "雨接近アラートをONにしました" : "雨接近アラートをOFFにしました",
                    Toast.LENGTH_SHORT).show();
        });

        btnMorningTime.setOnClickListener(v -> new TimePickerDialog(this,
                (view, hour, min) -> {
                    NotifySettings.saveMorning(this, cbMorning.isChecked(), hour, min);
                    NotifyScheduler.scheduleMorning(this);
                    updateNotifyLabels();
                    Toast.makeText(this, String.format(Locale.JAPAN, "朝の通知時刻を %d:%02d にしました", hour, min),
                            Toast.LENGTH_SHORT).show();
                }, NotifySettings.morningHour(this), NotifySettings.morningMin(this), true).show());
        btnEveningTime.setOnClickListener(v -> new TimePickerDialog(this,
                (view, hour, min) -> {
                    NotifySettings.saveEvening(this, cbEvening.isChecked(), hour, min);
                    NotifyScheduler.scheduleEvening(this);
                    updateNotifyLabels();
                    Toast.makeText(this, String.format(Locale.JAPAN, "夕方の通知時刻を %d:%02d にしました", hour, min),
                            Toast.LENGTH_SHORT).show();
                }, NotifySettings.eveningHour(this), NotifySettings.eveningMin(this), true).show());

        btnNotifyPermission.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATION);
            }
        });
        btnTest.setOnClickListener(v -> {
            Toast.makeText(this, "テスト通知を取得中…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                boolean ok = NotifyHelper.runScheduledNotification(this, "test");
                runOnUiThread(() -> Toast.makeText(this,
                        ok ? "テスト通知を出しました" : "テスト通知を出せませんでした（位置または通信を確認してください）",
                        Toast.LENGTH_LONG).show());
            }).start();
        });
        btnExactAlarm.setOnClickListener(v -> openExactAlarmSettings());
        btnBattery.setOnClickListener(v -> openBatterySettings());
    }

    private void updateNotifyLabels() {
        if (btnMorningTime != null) {
            btnMorningTime.setText(String.format(Locale.JAPAN, "朝の通知時刻: %d:%02d",
                    NotifySettings.morningHour(this), NotifySettings.morningMin(this)));
        }
        if (btnEveningTime != null) {
            btnEveningTime.setText(String.format(Locale.JAPAN, "夕方の通知時刻: %d:%02d",
                    NotifySettings.eveningHour(this), NotifySettings.eveningMin(this)));
        }
    }

    private void refreshNotifyStatus() {
        if (tvNotifyPerm == null) return;
        boolean allowed = NotifyHelper.notificationsAllowed(this);
        tvNotifyPerm.setText(allowed ? "通知の許可: 許可済み" : "通知の許可: 未許可（通知は届きません）");
        btnNotifyPermission.setEnabled(!allowed && Build.VERSION.SDK_INT >= 33);
        btnNotifyPermission.setText(allowed ? "通知は許可済み" : "通知を許可する");

        boolean exact = NotifyScheduler.canExact(this);
        tvExactStatus.setText(exact
                ? "正確なアラーム: 許可済み（定時通知は時刻どおりに届きます）"
                : "正確なアラーム: 未許可（定時通知が数分〜十数分遅れることがあります）");
        btnExactAlarm.setEnabled(!exact && Build.VERSION.SDK_INT >= 31);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean ignoring = pm != null && Build.VERSION.SDK_INT >= 23
                && pm.isIgnoringBatteryOptimizations(getPackageName());
        tvBatteryStatus.setText(ignoring
                ? "電池の最適化: 制限なし（除外済み）"
                : "電池の最適化: 最適化あり（通知が遅れたり止まったりすることがあります。制限なし推奨）");
        btnBattery.setText(ignoring ? "電池は「制限なし」です" : "電池を「制限なし」にする（推奨）");
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        openAppDetails();
    }

    private void openBatterySettings() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (Build.VERSION.SDK_INT >= 23 && pm != null
                && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                return;
            } catch (Exception ignored) {
            }
        }
        openAppDetails();
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    // ---------- 位置・更新 ----------

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
        refreshNotifyStatus();
        refreshUpdateUi();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            if (hasLocationPermission()) {
                Toast.makeText(this, "許可されました。更新します", Toast.LENGTH_SHORT).show();
                doUpdate();
            } else {
                Toast.makeText(this, "許可されませんでした", Toast.LENGTH_SHORT).show();
            }
            refreshUi();
        }
        if (requestCode == REQ_NOTIFICATION) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Toast.makeText(this, granted ? "通知が許可されました" : "通知が許可されませんでした",
                    Toast.LENGTH_SHORT).show();
            if (granted) NotifyScheduler.scheduleAll(this);
            refreshNotifyStatus();
        }
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void doUpdate() {
        tvCurrent.setText("更新中…（現在位置を測位しています）");
        new Thread(() -> {
            // 能動測位つきで全ウィジェットを更新する (内部で取得中表示→結果表示まで行う)
            WeatherUpdater.refreshAndRenderAll(this);
            runOnUiThread(() -> {
                refreshUi();
                if (!hasLocationPermission() || WeatherUpdater.getLastKnownLocation(this) == null
                        && !WeatherUpdater.hasCache(this)) {
                    Toast.makeText(this, "位置が取得できませんでした（測位に時間がかかっている可能性があります）", Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void refreshUi() {
        if (btnPermission != null) {
            btnPermission.setEnabled(!hasLocationPermission());
            btnPermission.setText(hasLocationPermission() ? "位置情報は許可済み" : "位置情報の許可");
        }
        if (tvCurrent == null) return;
        SharedPreferences p = WeatherUpdater.prefs(this);
        if (!WeatherUpdater.hasCache(this)) {
            if (hasLocationPermission()) {
                tvCurrent.setText("まだ天気データがありません。\n「今すぐ更新」を押してください。");
            }
            return;
        }
        float temp = p.getFloat("temp", 0);
        int humidity = p.getInt("humidity", 0);
        int code = p.getInt("code", 3);
        float windSpeed = p.getFloat("wind_speed", 0);
        float windDir = p.getFloat("wind_dir", 0);
        String place = p.getString("place", "");
        long fetchedAt = p.getLong("fetched_at", 0);
        String hhmm = new SimpleDateFormat("HH:mm", Locale.JAPAN).format(new Date(fetchedAt));
        tvCurrent.setText(String.format(Locale.JAPAN,
                "%s\n%s　%.1f℃\n湿度 %d%%　風 %s %.1f m/s %s\n（%s 取得）",
                place, WeatherCodes.label(code), temp,
                humidity, WeatherCodes.windDirName(windDir), windSpeed,
                WeatherCodes.windArrow(windDir), hhmm));
    }
}

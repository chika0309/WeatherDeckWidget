package com.wellvil.weatherdeckwidget;

import android.content.Context;
import android.content.SharedPreferences;

/** ウィジェットの見た目設定 (アプリ画面から変更し、全 provider の描画に反映する)。 */
public final class WidgetSettings {

    private static final String PREFS = "widget_settings";

    public static final String KEY_BG_ALPHA = "bg_alpha_pct";          // 背景の透過度 (不透明度%)
    public static final String KEY_WATERMARK = "watermark_pct";        // 透かしアイコンの濃さ%
    public static final String KEY_PANEL = "panel_pct";                // 文字の帯 (パネル) の濃さ%
    public static final String KEY_TEXT_SIZE = "text_size";            // 0=標準 1=大 2=特大 3=小
    public static final String KEY_SHOW_HOURLY = "show_hourly";        // 時間別予報 ON/OFF
    public static final String KEY_ICON_STYLE = "icon_style";          // 0=カラー 1=ピクトグラム 2=ドット絵 3=ソフト3D

    // 既定値 (v0.1.1 の見た目相当)
    public static final int DEFAULT_BG_ALPHA = 100;                    // 100% = 不透明
    public static final int DEFAULT_WATERMARK = 22;                    // alpha 55/255 ≒ 22%
    public static final int DEFAULT_PANEL = 35;                        // #59000000 ≒ 35%
    public static final int DEFAULT_TEXT_SIZE = 0;

    private WidgetSettings() {}

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static int bgAlphaPct(Context ctx) {
        return prefs(ctx).getInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA);
    }

    public static int watermarkPct(Context ctx) {
        return prefs(ctx).getInt(KEY_WATERMARK, DEFAULT_WATERMARK);
    }

    public static int panelPct(Context ctx) {
        return prefs(ctx).getInt(KEY_PANEL, DEFAULT_PANEL);
    }

    public static int textSizeMode(Context ctx) {
        return prefs(ctx).getInt(KEY_TEXT_SIZE, DEFAULT_TEXT_SIZE);
    }

    public static boolean showHourly(Context ctx) {
        return prefs(ctx).getBoolean(KEY_SHOW_HOURLY, true);
    }

    /** 文字サイズ倍率 (小/標準/大/特大)。 */
    public static float textScale(Context ctx) {
        switch (textSizeMode(ctx)) {
            case 1: return 1.2f;
            case 2: return 1.4f;
            case 3: return 0.85f;
            default: return 1.0f;
        }
    }

    public static int iconStyle(Context ctx) {
        return prefs(ctx).getInt(KEY_ICON_STYLE, 0);
    }

    public static int pctToAlpha(int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        return Math.round(pct * 255f / 100f);
    }

    public static void save(Context ctx, int bgPct, int watermarkPct, int panelPct,
                            int textSizeMode, boolean showHourly, int iconStyle) {
        prefs(ctx).edit()
                .putInt(KEY_BG_ALPHA, bgPct)
                .putInt(KEY_WATERMARK, watermarkPct)
                .putInt(KEY_PANEL, panelPct)
                .putInt(KEY_TEXT_SIZE, textSizeMode)
                .putBoolean(KEY_SHOW_HOURLY, showHourly)
                .putInt(KEY_ICON_STYLE, iconStyle)
                .apply();
    }
}

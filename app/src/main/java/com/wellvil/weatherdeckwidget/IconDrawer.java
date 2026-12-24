package com.wellvil.weatherdeckwidget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;

/**
 * 天気アイコンを Canvas で自作描画する (絵文字フォント依存なし)。
 * 雨=青いしずく / 雪=青緑の結晶 / 大雪=太い結晶 / 雨か雪=しずく+結晶半々 など、
 * 文字なしでも判別できる描き分けにする。
 */
public final class IconDrawer {

    private IconDrawer() {}

    /**
     * @param sizePx 正方形ビットマップの一辺
     * @param alpha  全体の不透明度 (透かし用は 40〜70 程度)
     */
    public static Bitmap draw(WeatherCodes.Cat cat, boolean isDay, int sizePx, int alpha) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float s = sizePx / 100f; // 100x100 座標系で描く
        c.scale(s, s);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setAlpha(alpha);

        switch (cat) {
            case CLEAR:
                if (isDay) drawSun(c, p, 50, 50, 26, alpha);
                else drawMoon(c, p, alpha);
                break;
            case PARTLY:
                if (isDay) drawSun(c, p, 36, 34, 17, alpha);
                else drawMoonSmall(c, p, alpha);
                drawCloud(c, p, 52, 62, 34, cloudColor(alpha), alpha);
                break;
            case CLOUD:
                drawCloud(c, p, 50, 55, 40, cloudColor(alpha), alpha);
                break;
            case FOG:
                drawCloud(c, p, 50, 42, 30, cloudColor(alpha), alpha);
                drawFogLines(c, p, alpha);
                break;
            case DRIZZLE:
                drawCloud(c, p, 50, 40, 34, cloudColor(alpha), alpha);
                drawDrops(c, p, alpha, 3, true);
                break;
            case RAIN:
                drawCloud(c, p, 50, 38, 34, cloudColor(alpha), alpha);
                drawBigDrop(c, p, 50, 82, alpha);
                break;
            case RAIN_SNOW:
                drawCloud(c, p, 50, 36, 32, cloudColor(alpha), alpha);
                drawBigDrop(c, p, 33, 82, alpha);
                drawCrystal(c, p, 68, 82, 13, snowColor(), alpha, 5f);
                break;
            case SNOW:
                drawCloud(c, p, 50, 38, 34, cloudColor(alpha), alpha);
                drawCrystal(c, p, 50, 80, 15, snowColor(), alpha, 5f);
                break;
            case HEAVY_SNOW:
                drawCloud(c, p, 50, 34, 34, cloudColor(alpha), alpha);
                drawCrystal(c, p, 36, 76, 15, snowColor(), alpha, 8f);
                drawCrystal(c, p, 65, 80, 12, snowColor(), alpha, 8f);
                // 積雪の線
                p.setColor(Color.WHITE);
                p.setAlpha(alpha);
                p.setStrokeWidth(5f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(18, 95, 82, 95, p);
                break;
            case THUNDER:
                drawCloud(c, p, 50, 38, 34, cloudColor(alpha), alpha);
                drawBolt(c, p, alpha);
                break;
            default:
                drawCloud(c, p, 50, 55, 38, cloudColor(alpha), alpha);
                break;
        }
        return bmp;
    }

    private static int cloudColor(int alpha) {
        return Color.rgb(238, 242, 245);
    }

    private static int snowColor() {
        return Color.rgb(64, 224, 208); // 青緑
    }

    private static void drawSun(Canvas c, Paint p, float cx, float cy, float r, int alpha) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.rgb(245, 166, 35));
        p.setAlpha(alpha);
        p.setStrokeWidth(5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45);
            float x1 = cx + (float) Math.cos(a) * (r + 5);
            float y1 = cy + (float) Math.sin(a) * (r + 5);
            float x2 = cx + (float) Math.cos(a) * (r + 13);
            float y2 = cy + (float) Math.sin(a) * (r + 13);
            c.drawLine(x1, y1, x2, y2, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(255, 201, 60));
        p.setAlpha(alpha);
        c.drawCircle(cx, cy, r, p);
    }

    private static void drawMoon(Canvas c, Paint p, int alpha) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(255, 236, 170));
        p.setAlpha(alpha);
        c.drawCircle(50, 50, 30, p);
        // 三日月に切り抜く
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(66, 38, 26, clear);
    }

    private static void drawMoonSmall(Canvas c, Paint p, int alpha) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(255, 236, 170));
        p.setAlpha(alpha);
        c.drawCircle(36, 34, 18, p);
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(46, 26, 15, clear);
    }

    private static void drawCloud(Canvas c, Paint p, float cx, float cy, float w, int color, int alpha) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setAlpha(alpha);
        float h = w * 0.62f;
        c.drawCircle(cx - w * 0.28f, cy + h * 0.18f, w * 0.30f, p);
        c.drawCircle(cx + w * 0.05f, cy - h * 0.12f, w * 0.38f, p);
        c.drawCircle(cx + w * 0.32f, cy + h * 0.18f, w * 0.27f, p);
        RectF base = new RectF(cx - w * 0.55f, cy + h * 0.05f, cx + w * 0.58f, cy + h * 0.48f);
        c.drawRoundRect(base, h * 0.24f, h * 0.24f, p);
    }

    private static void drawFogLines(Canvas c, Paint p, int alpha) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.rgb(220, 228, 233));
        p.setAlpha(alpha);
        p.setStrokeWidth(5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(24, 74, 76, 74, p);
        c.drawLine(30, 85, 82, 85, p);
        c.drawLine(20, 96, 64, 96, p);
    }

    private static void drawDrops(Canvas c, Paint p, int alpha, int n, boolean small) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.rgb(90, 170, 255));
        p.setAlpha(alpha);
        p.setStrokeWidth(4.5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        float[] xs = {32, 50, 68};
        for (int i = 0; i < Math.min(n, xs.length); i++) {
            c.drawLine(xs[i], 72, xs[i] - 4, 86, p);
        }
    }

    /** 青い大きな しずく (雨の主役記号)。 */
    private static void drawBigDrop(Canvas c, Paint p, float cx, float cy, int alpha) {
        Path path = new Path();
        path.moveTo(cx, cy - 16);
        path.cubicTo(cx + 11, cy + 2, cx + 12, cy + 6, cx + 12, cy + 10);
        path.cubicTo(cx + 12, cy + 17, cx + 7, cy + 21, cx, cy + 21);
        path.cubicTo(cx - 7, cy + 21, cx - 12, cy + 17, cx - 12, cy + 10);
        path.cubicTo(cx - 12, cy + 6, cx - 11, cy + 2, cx, cy - 16);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(64, 156, 255));
        p.setAlpha(alpha);
        c.drawPath(path, p);
    }

    /** 雪の結晶 (6方向の枝)。 */
    private static void drawCrystal(Canvas c, Paint p, float cx, float cy, float r, int color, int alpha, float width) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setAlpha(alpha);
        p.setStrokeWidth(width);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 6; i++) {
            double a = Math.toRadians(i * 60);
            float x2 = cx + (float) Math.cos(a) * r;
            float y2 = cy + (float) Math.sin(a) * r;
            c.drawLine(cx, cy, x2, y2, p);
            // 枝分かれ
            double b1 = a + Math.toRadians(35), b2 = a - Math.toRadians(35);
            float mx = cx + (float) Math.cos(a) * r * 0.55f;
            float my = cy + (float) Math.sin(a) * r * 0.55f;
            float bl = r * 0.42f;
            c.drawLine(mx, my, mx + (float) Math.cos(b1) * bl, my + (float) Math.sin(b1) * bl, p);
            c.drawLine(mx, my, mx + (float) Math.cos(b2) * bl, my + (float) Math.sin(b2) * bl, p);
        }
    }

    private static void drawBolt(Canvas c, Paint p, int alpha) {
        Path path = new Path();
        path.moveTo(56, 62);
        path.lineTo(38, 88);
        path.lineTo(50, 88);
        path.lineTo(44, 104);
        path.lineTo(66, 76);
        path.lineTo(54, 76);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.rgb(255, 214, 64));
        p.setAlpha(alpha);
        c.drawPath(path, p);
    }
}

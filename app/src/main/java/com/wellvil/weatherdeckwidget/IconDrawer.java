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
 *
 * 表示パターン (WidgetSettings の icon_style):
 *   0 = カラー (フラットな色付きイラスト)
 *   1 = ピクトグラム (白一色の太いシルエット。テレビの天気記号のような絵記号)
 *   2 = ドット絵 (カラー版を小さく描いて拡大した、レトロなピクセル画)
 *   3 = ソフト3D (v0.5.2 で追加。パステル色のグラデーションと柔らかい影で、
 *       粘土細工のようにぷっくり見せる。市販アイコンセットのイメージを
 *       参考に、描画コードでアレンジしたもの)
 * v0.4.1 の「はっきり」「ライン」は、色違い・線違いの小手先の差でしかなかったため、
 * v0.4.2 で見た目そのものが異なる2パターンに作り替えた (設定値は 1/2 のまま)。
 */
public final class IconDrawer {

    public static final int STYLE_COLOR = 0;
    public static final int STYLE_PICT = 1;
    public static final int STYLE_PIXEL = 2;
    public static final int STYLE_SOFT = 3;

    /** ドット絵の粗さ (この解像度で描いて拡大する)。 */
    private static final int PIXEL_GRID = 22;

    private IconDrawer() {}

    /**
     * @param sizePx 正方形ビットマップの一辺
     * @param alpha  全体の不透明度 (透かし用は 40〜70 程度)
     */
    public static Bitmap draw(WeatherCodes.Cat cat, boolean isDay, int sizePx, int alpha) {
        return draw(cat, isDay, sizePx, alpha, STYLE_COLOR);
    }

    public static Bitmap draw(WeatherCodes.Cat cat, boolean isDay, int sizePx, int alpha, int style) {
        if (style == STYLE_PIXEL) {
            // ドット絵: カラー版を粗い解像度で描き、補間なしで拡大する
            Bitmap small = draw(cat, isDay, PIXEL_GRID, alpha, STYLE_COLOR);
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas oc = new Canvas(out);
            Paint np = new Paint();
            np.setFilterBitmap(false);
            np.setDither(false);
            oc.drawBitmap(small, null, new RectF(0, 0, sizePx, sizePx), np);
            return out;
        }

        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float s = sizePx / 100f; // 100x100 座標系で描く
        c.scale(s, s);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setAlpha(alpha);
        if (style == STYLE_SOFT) {
            drawSoft(c, p, cat, isDay, alpha);
            return bmp;
        }
        boolean pict = style == STYLE_PICT;

        switch (cat) {
            case CLEAR:
                if (isDay) drawSun(c, p, 50, 50, 26, alpha, pict);
                else drawMoon(c, p, alpha, pict);
                break;
            case PARTLY:
                if (isDay) drawSun(c, p, 36, 34, 17, alpha, pict);
                else drawMoonSmall(c, p, alpha, pict);
                drawCloud(c, p, 52, 62, 34, alpha, pict);
                break;
            case CLOUD:
                drawCloud(c, p, 50, 55, 40, alpha, pict);
                break;
            case FOG:
                drawCloud(c, p, 50, 42, 30, alpha, pict);
                drawFogLines(c, p, alpha, pict);
                break;
            case DRIZZLE:
                drawCloud(c, p, 50, 40, 34, alpha, pict);
                drawDrops(c, p, alpha, 3, pict);
                break;
            case RAIN:
                drawCloud(c, p, 50, 38, 34, alpha, pict);
                drawBigDrop(c, p, 50, 82, alpha, pict);
                break;
            case RAIN_SNOW:
                drawCloud(c, p, 50, 36, 32, alpha, pict);
                drawBigDrop(c, p, 33, 82, alpha, pict);
                drawCrystal(c, p, 68, 82, 13, snowColor(pict), alpha, 5f, pict);
                break;
            case SNOW:
                drawCloud(c, p, 50, 38, 34, alpha, pict);
                drawCrystal(c, p, 50, 80, 15, snowColor(pict), alpha, 5f, pict);
                break;
            case HEAVY_SNOW:
                drawCloud(c, p, 50, 34, 34, alpha, pict);
                drawCrystal(c, p, 36, 76, 15, snowColor(pict), alpha, 8f, pict);
                drawCrystal(c, p, 65, 80, 12, snowColor(pict), alpha, 8f, pict);
                // 積雪の線
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Color.WHITE);
                p.setAlpha(alpha);
                p.setStrokeWidth(pict ? 7f : 5f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(18, 95, 82, 95, p);
                break;
            case THUNDER:
                drawCloud(c, p, 50, 38, 34, alpha, pict);
                drawBolt(c, p, alpha, pict);
                break;
            default:
                drawCloud(c, p, 50, 55, 38, alpha, pict);
                break;
        }
        return bmp;
    }

    // ===== ソフト3D (STYLE_SOFT) =====
    // グラデーションの色には alpha を織り込み、Paint 側の alpha は 255 に戻して使う
    // (シェーダー描画で二重に薄くなるのを防ぐ)。

    private static void drawSoft(Canvas c, Paint p, WeatherCodes.Cat cat, boolean isDay, int alpha) {
        switch (cat) {
            case CLEAR:
                if (isDay) {
                    softSun(c, p, 50, 50, 25, alpha);
                } else {
                    softMoon(c, p, 46, 52, 27, alpha);
                    softStar(c, p, 75, 25, 7, alpha);
                    softStar(c, p, 83, 47, 5, alpha);
                }
                break;
            case PARTLY:
                if (isDay) softSun(c, p, 66, 30, 15, alpha);
                else softMoon(c, p, 68, 29, 15, alpha);
                softCloud(c, p, 45, 62, 37, alpha);
                break;
            case CLOUD:
                softCloud(c, p, 50, 54, 43, alpha);
                break;
            case FOG:
                softCloud(c, p, 50, 40, 33, alpha);
                softFogLines(c, p, alpha);
                break;
            case DRIZZLE:
                softCloud(c, p, 50, 40, 35, alpha);
                softDrop(c, p, 32, 80, 7, alpha);
                softDrop(c, p, 50, 83, 7, alpha);
                softDrop(c, p, 68, 80, 7, alpha);
                break;
            case RAIN:
                softCloud(c, p, 50, 37, 35, alpha);
                softDrop(c, p, 50, 79, 15, alpha);
                break;
            case RAIN_SNOW:
                softCloud(c, p, 50, 36, 33, alpha);
                softDrop(c, p, 33, 80, 12, alpha);
                drawCrystal(c, p, 68, 80, 12, Color.rgb(174, 226, 255), alpha, 6f, false);
                break;
            case SNOW:
                softCloud(c, p, 50, 37, 35, alpha);
                drawCrystal(c, p, 50, 79, 14, Color.rgb(174, 226, 255), alpha, 6.5f, false);
                break;
            case HEAVY_SNOW:
                softCloud(c, p, 50, 33, 35, alpha);
                drawCrystal(c, p, 36, 74, 13, Color.rgb(174, 226, 255), alpha, 7.5f, false);
                drawCrystal(c, p, 65, 78, 11, Color.rgb(174, 226, 255), alpha, 7.5f, false);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Color.WHITE);
                p.setAlpha(alpha);
                p.setStrokeWidth(6f);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(18, 95, 82, 95, p);
                break;
            case THUNDER:
                softCloud(c, p, 50, 37, 35, alpha);
                softBolt(c, p, alpha);
                break;
            default:
                softCloud(c, p, 50, 54, 40, alpha);
                break;
        }
    }

    /** ぷっくりした雲。柔らかい影→縦グラデーションの本体、の順に描く。 */
    private static void softCloud(Canvas c, Paint p, float cx, float cy, float w, int alpha) {
        float h = w * 0.62f;
        // 影 (少し下にずらした同形シルエット)
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb((int) (alpha * 0.28f), 58, 96, 140));
        p.setAlpha(255);
        cloudSilhouette(c, p, cx, cy + 3f, w, h);
        // 本体 (上が白、下が水色のグラデーション)
        p.setShader(new android.graphics.LinearGradient(0, cy - h * 0.55f, 0, cy + h * 0.55f,
                Color.argb(alpha, 255, 255, 255), Color.argb(alpha, 164, 203, 240),
                android.graphics.Shader.TileMode.CLAMP));
        cloudSilhouette(c, p, cx, cy, w, h);
        p.setShader(null);
    }

    private static void cloudSilhouette(Canvas c, Paint p, float cx, float cy, float w, float h) {
        c.drawCircle(cx - w * 0.28f, cy + h * 0.18f, w * 0.30f, p);
        c.drawCircle(cx + w * 0.05f, cy - h * 0.12f, w * 0.38f, p);
        c.drawCircle(cx + w * 0.32f, cy + h * 0.18f, w * 0.27f, p);
        RectF base = new RectF(cx - w * 0.55f, cy + h * 0.05f, cx + w * 0.58f, cy + h * 0.48f);
        c.drawRoundRect(base, h * 0.24f, h * 0.24f, p);
    }

    /** 丸みのある太陽。太い光条＋中心が明るい放射グラデーション。 */
    private static void softSun(Canvas c, Paint p, float cx, float cy, float r, int alpha) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.argb(alpha, 255, 176, 66));
        p.setAlpha(255);
        p.setStrokeWidth(r * 0.34f);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45 + 22);
            float x1 = cx + (float) Math.cos(a) * (r + 4);
            float y1 = cy + (float) Math.sin(a) * (r + 4);
            float x2 = cx + (float) Math.cos(a) * (r + 11);
            float y2 = cy + (float) Math.sin(a) * (r + 11);
            c.drawLine(x1, y1, x2, y2, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.6f,
                Color.argb(alpha, 255, 240, 150), Color.argb(alpha, 255, 178, 44),
                android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    /** 黄色い三日月 (グラデーション)。 */
    private static void softMoon(Canvas c, Paint p, float cx, float cy, float r, int alpha) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(cx, cy - r, cx, cy + r,
                Color.argb(alpha, 255, 243, 176), Color.argb(alpha, 255, 201, 60),
                android.graphics.Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(cx + r * 0.55f, cy - r * 0.45f, r * 0.82f, clear);
    }

    /** 4方向に尖った小さな星 (キラキラ)。 */
    private static void softStar(Canvas c, Paint p, float cx, float cy, float s, int alpha) {
        Path path = new Path();
        path.moveTo(cx, cy - s);
        path.quadTo(cx + s * 0.14f, cy - s * 0.14f, cx + s, cy);
        path.quadTo(cx + s * 0.14f, cy + s * 0.14f, cx, cy + s);
        path.quadTo(cx - s * 0.14f, cy + s * 0.14f, cx - s, cy);
        path.quadTo(cx - s * 0.14f, cy - s * 0.14f, cx, cy - s);
        path.close();
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(alpha, 255, 213, 79));
        p.setAlpha(255);
        c.drawPath(path, p);
    }

    /** 丸みのあるしずく (縦グラデーション)。r は全体の高さの目安。 */
    private static void softDrop(Canvas c, Paint p, float cx, float cy, float r, int alpha) {
        Path path = new Path();
        path.moveTo(cx, cy - r);
        path.cubicTo(cx + r * 0.72f, cy + r * 0.05f, cx + r * 0.78f, cy + r * 0.35f, cx + r * 0.78f, cy + r * 0.55f);
        path.cubicTo(cx + r * 0.78f, cy + r * 0.85f, cx + r * 0.45f, cy + r, cx, cy + r);
        path.cubicTo(cx - r * 0.45f, cy + r, cx - r * 0.78f, cy + r * 0.85f, cx - r * 0.78f, cy + r * 0.55f);
        path.cubicTo(cx - r * 0.78f, cy + r * 0.35f, cx - r * 0.72f, cy + r * 0.05f, cx, cy - r);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(cx, cy - r, cx, cy + r,
                Color.argb(alpha, 140, 205, 255), Color.argb(alpha, 52, 130, 246),
                android.graphics.Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawPath(path, p);
        p.setShader(null);
    }

    private static void softFogLines(Canvas c, Paint p, int alpha) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.argb(alpha, 174, 216, 245));
        p.setAlpha(255);
        p.setStrokeWidth(6f);
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(24, 74, 76, 74, p);
        c.drawLine(30, 85, 82, 85, p);
        c.drawLine(20, 96, 64, 96, p);
    }

    /** 稲妻 (縦グラデーション)。 */
    private static void softBolt(Canvas c, Paint p, int alpha) {
        Path path = new Path();
        path.moveTo(56, 62);
        path.lineTo(38, 88);
        path.lineTo(50, 88);
        path.lineTo(44, 104);
        path.lineTo(66, 76);
        path.lineTo(54, 76);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new android.graphics.LinearGradient(0, 62, 0, 104,
                Color.argb(alpha, 255, 226, 89), Color.argb(alpha, 255, 167, 38),
                android.graphics.Shader.TileMode.CLAMP));
        p.setAlpha(255);
        c.drawPath(path, p);
        p.setShader(null);
    }

    private static int snowColor(boolean pict) {
        if (pict) return Color.WHITE;
        return Color.rgb(64, 224, 208); // 青緑
    }

    private static void drawSun(Canvas c, Paint p, float cx, float cy, float r, int alpha, boolean pict) {
        if (pict) {
            // ピクトグラム: 三角の光条＋丸のシルエット (白一色)
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            p.setAlpha(alpha);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45);
                double spread = 0.34;
                float tipX = cx + (float) Math.cos(a) * (r + 17);
                float tipY = cy + (float) Math.sin(a) * (r + 17);
                float b1x = cx + (float) Math.cos(a - spread) * (r + 2);
                float b1y = cy + (float) Math.sin(a - spread) * (r + 2);
                float b2x = cx + (float) Math.cos(a + spread) * (r + 2);
                float b2y = cy + (float) Math.sin(a + spread) * (r + 2);
                Path tri = new Path();
                tri.moveTo(b1x, b1y);
                tri.lineTo(tipX, tipY);
                tri.lineTo(b2x, b2y);
                tri.close();
                c.drawPath(tri, p);
            }
            c.drawCircle(cx, cy, r, p);
            return;
        }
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

    private static void drawMoon(Canvas c, Paint p, int alpha, boolean pict) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(pict ? Color.WHITE : Color.rgb(255, 236, 170));
        p.setAlpha(alpha);
        c.drawCircle(50, 50, 30, p);
        // 三日月に切り抜く
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(66, 38, 26, clear);
    }

    private static void drawMoonSmall(Canvas c, Paint p, int alpha, boolean pict) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(pict ? Color.WHITE : Color.rgb(255, 236, 170));
        p.setAlpha(alpha);
        c.drawCircle(36, 34, 18, p);
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawCircle(46, 26, 15, clear);
    }

    private static void drawCloud(Canvas c, Paint p, float cx, float cy, float w, int alpha, boolean pict) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(pict ? Color.WHITE : Color.rgb(238, 242, 245));
        p.setAlpha(alpha);
        float h = w * 0.62f;
        c.drawCircle(cx - w * 0.28f, cy + h * 0.18f, w * 0.30f, p);
        c.drawCircle(cx + w * 0.05f, cy - h * 0.12f, w * 0.38f, p);
        c.drawCircle(cx + w * 0.32f, cy + h * 0.18f, w * 0.27f, p);
        RectF base = new RectF(cx - w * 0.55f, cy + h * 0.05f, cx + w * 0.58f, cy + h * 0.48f);
        c.drawRoundRect(base, h * 0.24f, h * 0.24f, p);
    }

    private static void drawFogLines(Canvas c, Paint p, int alpha, boolean pict) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(pict ? Color.WHITE : Color.rgb(220, 228, 233));
        p.setAlpha(alpha);
        p.setStrokeWidth(pict ? 6.5f : 5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(24, 74, 76, 74, p);
        c.drawLine(30, 85, 82, 85, p);
        c.drawLine(20, 96, 64, 96, p);
    }

    private static void drawDrops(Canvas c, Paint p, int alpha, int n, boolean pict) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(pict ? Color.WHITE : Color.rgb(90, 170, 255));
        p.setAlpha(alpha);
        p.setStrokeWidth(pict ? 6.5f : 4.5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        float[] xs = {32, 50, 68};
        for (int i = 0; i < Math.min(n, xs.length); i++) {
            c.drawLine(xs[i], 72, xs[i] - 4, 86, p);
        }
    }

    /** 大きな しずく (雨の主役記号)。ピクトグラムでは白いシルエットになる。 */
    private static void drawBigDrop(Canvas c, Paint p, float cx, float cy, int alpha, boolean pict) {
        Path path = new Path();
        path.moveTo(cx, cy - 16);
        path.cubicTo(cx + 11, cy + 2, cx + 12, cy + 6, cx + 12, cy + 10);
        path.cubicTo(cx + 12, cy + 17, cx + 7, cy + 21, cx, cy + 21);
        path.cubicTo(cx - 7, cy + 21, cx - 12, cy + 17, cx - 12, cy + 10);
        path.cubicTo(cx - 12, cy + 6, cx - 11, cy + 2, cx, cy - 16);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(pict ? Color.WHITE : Color.rgb(64, 156, 255));
        p.setAlpha(alpha);
        c.drawPath(path, p);
    }

    /** 雪の結晶 (6方向の枝)。 */
    private static void drawCrystal(Canvas c, Paint p, float cx, float cy, float r, int color, int alpha, float width, boolean pict) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setAlpha(alpha);
        p.setStrokeWidth(pict ? width * 1.4f : width);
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

    private static void drawBolt(Canvas c, Paint p, int alpha, boolean pict) {
        Path path = new Path();
        path.moveTo(56, 62);
        path.lineTo(38, 88);
        path.lineTo(50, 88);
        path.lineTo(44, 104);
        path.lineTo(66, 76);
        path.lineTo(54, 76);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(pict ? Color.WHITE : Color.rgb(255, 214, 64));
        p.setAlpha(alpha);
        c.drawPath(path, p);
    }
}

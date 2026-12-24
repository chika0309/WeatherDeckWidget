package com.wellvil.weatherdeckwidget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.RemoteViews;

/** 全サイズ共通の AppWidgetProvider 基底クラス。描画・取得は WeatherUpdater に委譲する。 */
public abstract class BaseWeatherWidgetProvider extends AppWidgetProvider {

    protected abstract WeatherUpdater.Kind kind();

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        // まずキャッシュで即描画し、その後バックグラウンドで最新化する
        WeatherUpdater.renderKind(context, WeatherUpdater.RenderState.OK, kind());
        startRefresh(context);
        // 定期更新チェーンが切れていたら張り直す (v0.3.2)
        NotifyScheduler.scheduleWidgetRefresh(context, 0);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        // サイズ変更時はキャッシュで即再描画する (縦型⇔横型レイアウトの切り替えを含む。再取得はしない)
        WeatherUpdater.RenderState state = WeatherUpdater.hasCache(context)
                ? WeatherUpdater.RenderState.OK : WeatherUpdater.RenderState.NO_LOCATION;
        RemoteViews views = WeatherUpdater.buildViews(context, state, kind(), appWidgetId);
        appWidgetManager.updateAppWidget(appWidgetId, views);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (WeatherUpdater.ACTION_UPDATE.equals(intent.getAction())) {
            startRefresh(context);
        }
    }

    private void startRefresh(Context context) {
        final Context appCtx = context.getApplicationContext();
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                WeatherUpdater.refreshAndRenderAll(appCtx);
            } finally {
                result.finish();
            }
        }).start();
    }
}

package com.wellvil.weatherdeckwidget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 定時通知・雨チェックのアラーム発火と、再起動／アプリ更新後の再登録を受けるレシーバー。
 * 発火時はまず次回を再登録してから (チェーンが切れないように)、バックグラウンドで通知処理を行う。
 */
public class NotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        final Context appCtx = context.getApplicationContext();

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            NotifyScheduler.scheduleAll(appCtx);
            // v0.4.4: 起動時にも1回取得しに行く (従来は次の30分チェーンまで
            // 電源を切る前の天気が残り続けた)。起動直後はネットワークが
            // まだ使えず失敗することが多いが、その場合は WeatherUpdater
            // 側のリトライ (1分後〜) が引き継ぐ。
            final PendingResult bootResult = goAsync();
            new Thread(() -> {
                try {
                    WeatherUpdater.refreshBackground(appCtx);
                } finally {
                    bootResult.finish();
                }
            }).start();
            return;
        }

        final String kind;
        if (NotifyScheduler.ACTION_MORNING.equals(action)) {
            NotifyScheduler.scheduleMorning(appCtx); // 次回 (明日) を先に再登録
            kind = "morning";
        } else if (NotifyScheduler.ACTION_EVENING.equals(action)) {
            NotifyScheduler.scheduleEvening(appCtx);
            kind = "evening";
        } else if (NotifyScheduler.ACTION_RAIN_CHECK.equals(action)) {
            NotifyScheduler.scheduleRainCheck(appCtx, NotifyScheduler.RAIN_INTERVAL_MS); // 次の1時間後
            kind = "rain";
        } else if (NotifyScheduler.ACTION_WIDGET_REFRESH.equals(action)) {
            NotifyScheduler.scheduleWidgetRefresh(appCtx, NotifyScheduler.REFRESH_INTERVAL_MS); // 次の30分後
            kind = "refresh";
        } else if (NotifyScheduler.ACTION_WIDGET_RETRY.equals(action)) {
            // v0.4.4: 取得失敗時のリトライ。再登録は refreshBackground 側の
            // 成否で行う (成功=リセット、失敗=次のリトライ予約)。
            kind = "refresh";
        } else {
            return;
        }

        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                if ("rain".equals(kind)) {
                    NotifyHelper.runRainCheck(appCtx);
                } else if ("refresh".equals(kind)) {
                    WeatherUpdater.refreshBackground(appCtx);
                } else {
                    NotifyHelper.runScheduledNotification(appCtx, kind);
                }
            } finally {
                result.finish();
            }
        }).start();
    }
}

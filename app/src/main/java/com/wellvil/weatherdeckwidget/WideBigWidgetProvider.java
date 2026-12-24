package com.wellvil.weatherdeckwidget;

/** ワイド大 4×3 (ワイドの拡大版)。 */
public class WideBigWidgetProvider extends BaseWeatherWidgetProvider {
    @Override
    protected WeatherUpdater.Kind kind() {
        return WeatherUpdater.Kind.WIDE_BIG;
    }
}

package com.wellvil.weatherdeckwidget;

/** ミニ 2×2 (正方形型)。 */
public class MiniWidgetProvider extends BaseWeatherWidgetProvider {
    @Override
    protected WeatherUpdater.Kind kind() {
        return WeatherUpdater.Kind.MINI;
    }
}

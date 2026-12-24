package com.wellvil.weatherdeckwidget;

/** ワイド 4×2 (v0.1 からの既存 provider。クラス名を変えると設置済みウィジェットが消えるため不変)。 */
public class WeatherWidgetProvider extends BaseWeatherWidgetProvider {
    @Override
    protected WeatherUpdater.Kind kind() {
        return WeatherUpdater.Kind.WIDE;
    }
}

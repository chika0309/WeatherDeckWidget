package com.wellvil.weatherdeckwidget;

/** コンパクト 4×1 (1行型)。 */
public class CompactWidgetProvider extends BaseWeatherWidgetProvider {
    @Override
    protected WeatherUpdater.Kind kind() {
        return WeatherUpdater.Kind.COMPACT;
    }
}

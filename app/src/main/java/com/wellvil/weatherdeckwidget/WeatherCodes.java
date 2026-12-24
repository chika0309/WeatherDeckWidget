package com.wellvil.weatherdeckwidget;

/** WMO weather_code (Open-Meteo) の分類と日本語文。 */
public final class WeatherCodes {

    public enum Cat {
        CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, RAIN_SNOW, SNOW, HEAVY_SNOW, THUNDER, UNKNOWN
    }

    private WeatherCodes() {}

    public static Cat category(int code) {
        switch (code) {
            case 0: return Cat.CLEAR;
            case 1:
            case 2: return Cat.PARTLY;
            case 3: return Cat.CLOUD;
            case 45:
            case 48: return Cat.FOG;
            case 51:
            case 53:
            case 55:
            case 56:
            case 57: return Cat.DRIZZLE;
            case 61:
            case 63:
            case 65:
            case 80:
            case 81:
            case 82: return Cat.RAIN;
            case 66:
            case 67: return Cat.RAIN_SNOW; // 凍雨は「雨か雪」として描き分け
            case 71:
            case 73:
            case 77:
            case 85: return Cat.SNOW;
            case 75:
            case 86: return Cat.HEAVY_SNOW;
            case 95:
            case 96:
            case 99: return Cat.THUNDER;
            default: return Cat.UNKNOWN;
        }
    }

    public static String label(int code) {
        switch (code) {
            case 0: return "快晴";
            case 1: return "晴れ";
            case 2: return "晴れ時々曇り";
            case 3: return "曇り";
            case 45:
            case 48: return "霧";
            case 51:
            case 53:
            case 55: return "霧雨";
            case 56:
            case 57: return "凍る霧雨";
            case 61: return "小雨";
            case 63: return "雨";
            case 65: return "大雨";
            case 66:
            case 67: return "雨か雪";
            case 71: return "小雪";
            case 73: return "雪";
            case 75: return "大雪";
            case 77: return "雪あられ";
            case 80:
            case 81:
            case 82: return "にわか雨";
            case 85: return "にわか雪";
            case 86: return "大雪";
            case 95: return "雷雨";
            case 96:
            case 99: return "雷雨・ひょう";
            default: return "---";
        }
    }

    /** 背景色 (ARGB)。天気と昼夜で変える。 */
    public static int backgroundColor(Cat cat, boolean isDay) {
        if (!isDay) {
            switch (cat) {
                case RAIN:
                case THUNDER: return 0xFF16283F;
                case SNOW:
                case HEAVY_SNOW:
                case RAIN_SNOW: return 0xFF27364A;
                case CLEAR: return 0xFF101E33;
                default: return 0xFF1C2733;
            }
        }
        switch (cat) {
            case CLEAR: return 0xFF3D8BC2;   // 明るい青
            case PARTLY: return 0xFF5B93BE;
            case CLOUD: return 0xFF6E7B85;   // グレー
            case FOG: return 0xFF7A8288;
            case DRIZZLE:
            case RAIN: return 0xFF274B73;    // 濃い青
            case THUNDER: return 0xFF1F3350;
            case RAIN_SNOW: return 0xFF51748F;
            case SNOW: return 0xFF7FA8C9;    // 白っぽい青
            case HEAVY_SNOW: return 0xFF6E97BC;
            default: return 0xFF3D7DC2;
        }
    }

    /** 16方位の日本語名。deg は風が吹いてくる方向。 */
    public static String windDirName(double deg) {
        String[] names = {"北", "北北東", "北東", "東北東", "東", "東南東", "南東", "南南東",
                "南", "南南西", "南西", "西南西", "西", "西北西", "北西", "北北西"};
        int idx = (int) Math.floor(((deg % 360) + 360) % 360 / 22.5 + 0.5) % 16;
        return names[idx];
    }

    /** 風が吹いていく方向の矢印 (8方向)。 */
    public static String windArrow(double fromDeg) {
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"}; // 北へ, 北東へ, ...
        double to = ((fromDeg + 180) % 360 + 360) % 360;
        int idx = (int) Math.floor(to / 45.0 + 0.5) % 8;
        return arrows[idx];
    }
}

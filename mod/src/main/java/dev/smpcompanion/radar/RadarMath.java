package dev.smpcompanion.radar;

/**
 * Géométrie du radar. Convention Minecraft : yaw 0 = sud (+z), 90 = ouest (-x), 180 = nord, 270 = est ;
 * tourner à droite <em>augmente</em> le yaw.
 */
public final class RadarMath {

    private RadarMath() { }

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};

    /** Yaw qu'il faudrait avoir pour regarder de (fx, fz) vers (tx, tz). */
    public static double yawTo(double fx, double fz, double tx, double tz) {
        return Math.toDegrees(Math.atan2(-(tx - fx), tz - fz));
    }

    /** Angle relatif à la direction du regard, dans [-180, 180). Positif = à droite. */
    public static double relativeAngle(double playerYaw, double targetYaw) {
        double a = (targetYaw - playerYaw) % 360.0;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }

    /** Flèche à 8 directions pour un angle relatif (↑ = droit devant, → = à droite). */
    public static String arrow(double relativeDeg) {
        int idx = (int) Math.round(wrap360(relativeDeg) / 45.0) % 8;
        return ARROWS[idx];
    }

    /** Point cardinal d'un yaw Minecraft (180 = nord). */
    public static String compass(double yaw) {
        int idx = (int) Math.round(wrap360(yaw - 180.0) / 45.0) % 8;
        return COMPASS[idx];
    }

    public static double distance3d(double dx, double dy, double dz) {
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double wrap360(double deg) {
        double a = deg % 360.0;
        return a < 0 ? a + 360.0 : a;
    }
}

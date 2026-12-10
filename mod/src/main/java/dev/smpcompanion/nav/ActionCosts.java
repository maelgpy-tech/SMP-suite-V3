package dev.smpcompanion.nav;

/**
 * Coûts des mouvements, exprimés en <b>ticks</b> (20 par seconde) : ainsi « coût total » ≈ durée du
 * trajet, et comparer une chute à un détour à pied a un sens physique.
 *
 * <p>Les vitesses sont les valeurs de jeu connues (sprint 5,612 blocs/s, marche 4,317, eau ~2,2,
 * échelle ~2,35 en montée). Les temps de chute viennent de la simulation de la gravité du jeu
 * (accélération 0,08 par tick, frottement 0,98), calculée ici une fois pour toutes.
 */
public final class ActionCosts {

    private ActionCosts() { }

    public static final double SPRINT_ONE_BLOCK = 20 / 5.612;       // ≈ 3,56
    public static final double SPRINT_DIAGONAL = SPRINT_ONE_BLOCK * Math.sqrt(2);
    public static final double WATER_ONE_BLOCK = 20 / 2.2;          // ≈ 9,09
    public static final double WATER_DIAGONAL = WATER_ONE_BLOCK * Math.sqrt(2);
    public static final double LADDER_UP = 20 / 2.35;               // ≈ 8,51
    public static final double LADDER_DOWN = 20 / 3.0;              // ≈ 6,67

    /** Sauter d'un bloc prend ~3 ticks de montée, mais le timing et l'atterrissage coûtent du temps. */
    public static final double ASCEND_PENALTY = 2.0;
    /** Léger surcoût pour longer un danger (lave, cactus...) : on préfère passer à distance. */
    public static final double NEAR_DANGER_PENALTY = 3.0;

    /** Une chute de n blocs coûte autant de ticks qu'elle dure. FALL_TICKS[n], n = 0..MAX_TABLE. */
    private static final int MAX_TABLE = 16;
    private static final double[] FALL_TICKS = new double[MAX_TABLE + 1];

    static {
        for (int n = 0; n <= MAX_TABLE; n++) {
            FALL_TICKS[n] = simulateFall(n);
        }
    }

    public static double fallTicks(int blocks) {
        return FALL_TICKS[Math.max(0, Math.min(blocks, MAX_TABLE))];
    }

    /** Temps de chute (ticks) sur {@code distance} blocs, interpolé sur le dernier tick. */
    static double simulateFall(double distance) {
        double vy = 0;          // vitesse de chute, en blocs/tick (positive vers le bas)
        double fallen = 0;
        int ticks = 0;
        while (true) {
            vy = (vy + 0.08) * 0.98;
            if (fallen + vy >= distance) {
                return ticks + (distance - fallen) / vy;
            }
            fallen += vy;
            ticks++;
        }
    }
}

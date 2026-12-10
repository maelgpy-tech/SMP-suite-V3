package dev.smpcompanion.nav;

/** Un objectif de navigation : savoir quand on y est, et estimer le coût restant (heuristique A*). */
public interface Goal {

    boolean isInGoal(int x, int y, int z);

    /** Estimation du coût restant, en ticks. Doit être rapide : appelée pour chaque nœud créé. */
    double heuristic(int x, int y, int z);

    /** Un bloc précis (où l'on se tient, les pieds à cette hauteur). */
    static Goal block(int gx, int gy, int gz) {
        return new Goal() {
            @Override
            public boolean isInGoal(int x, int y, int z) {
                return x == gx && y == gy && z == gz;
            }

            @Override
            public double heuristic(int x, int y, int z) {
                return flatCost(x - gx, z - gz) + verticalCost(gy - y);
            }
        };
    }

    /** À moins de {@code radius} blocs (horizontalement) de la cible, à ±2 blocs de hauteur : pour suivre un ami. */
    static Goal near(int gx, int gy, int gz, double radius) {
        double r2 = radius * radius;
        return new Goal() {
            @Override
            public boolean isInGoal(int x, int y, int z) {
                int dx = x - gx;
                int dz = z - gz;
                return dx * dx + dz * dz <= r2 && Math.abs(y - gy) <= 2;
            }

            @Override
            public double heuristic(int x, int y, int z) {
                double d = flatDistance(x - gx, z - gz) - radius;
                return d <= 0 ? 0 : d * ActionCosts.SPRINT_ONE_BLOCK;
            }
        };
    }

    /** Une colonne (x, z), à n'importe quelle hauteur. */
    static Goal xz(int gx, int gz) {
        return new Goal() {
            @Override
            public boolean isInGoal(int x, int y, int z) {
                return x == gx && z == gz;
            }

            @Override
            public double heuristic(int x, int y, int z) {
                return flatCost(x - gx, z - gz);
            }
        };
    }

    /** Distance « octile » : la longueur d'un trajet à 8 directions sans obstacle. */
    private static double flatDistance(int dx, int dz) {
        int a = Math.abs(dx);
        int b = Math.abs(dz);
        return Math.max(a, b) + (Math.sqrt(2) - 1) * Math.min(a, b);
    }

    private static double flatCost(int dx, int dz) {
        return flatDistance(dx, dz) * ActionCosts.SPRINT_ONE_BLOCK;
    }

    /** Monter coûte (un saut par bloc) ; descendre est quasi gratuit : on ne le compte pas. */
    private static double verticalCost(int dy) {
        return dy > 0 ? dy * ActionCosts.ASCEND_PENALTY : 0;
    }
}

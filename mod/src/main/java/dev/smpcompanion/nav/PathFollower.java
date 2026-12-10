package dev.smpcompanion.nav;

/**
 * Suit un {@link Path} en produisant un {@link Steer} par tick.
 *
 * <p>Trois optimisations de fluidité par rapport à un suivi nœud par nœud :
 * <ol>
 *   <li><b>Lissage par ligne de vue</b> : un A* à 8 directions produit des escaliers (droite, diagonale,
 *       droite...). Tant qu'un segment plat est dégagé en ligne droite (largeur du joueur comprise), on
 *       vise directement le nœud le plus lointain atteignable : trajectoire courbe, moins de virages.</li>
 *   <li><b>Saut au bon moment</b> : on ne saute que sur le dernier bloc avant une marche, pas dès qu'on
 *       l'aperçoit, pour ne pas perdre de vitesse ni d'élan.</li>
 *   <li><b>Résilience</b> : on avance l'index sur le nœud <em>le plus lointain</em> déjà atteint (si un
 *       saut ou une poussée nous fait dépasser), et on demande un nouveau calcul si on est bloqué ou
 *       écarté, au lieu de s'obstiner.</li>
 * </ol>
 */
public final class PathFollower {

    private static final int LOOKAHEAD = 10;
    private static final double REACH_HORIZONTAL = 0.45;
    private static final double REACH_VERTICAL = 1.1;
    private static final double OFF_PATH_DISTANCE = 4.0;
    private static final int STUCK_TICKS = 35;
    private static final double STUCK_MOVE = 0.12;
    private static final double PLAYER_HALF_WIDTH = 0.3;

    private final Path path;
    private final WorldView world;
    private int index;       // dernier nœud atteint
    private int ticks;
    private int maxTicks;

    private double stuckRefX = Double.NaN;
    private double stuckRefY;
    private double stuckRefZ;
    private int stuckTicks;

    public PathFollower(Path path, WorldView world) {
        this.path = path;
        this.world = world;
        this.maxTicks = 60 * Math.max(1, path.length()) + 200; // ~3 s par nœud au pire
    }

    public Path path() {
        return path;
    }

    public int index() {
        return index;
    }

    public Steer tick(double px, double py, double pz, boolean onGround, boolean inWater, boolean canSprint) {
        int n = path.length();
        ticks++;

        // 1. Avancer sur le nœud le plus lointain déjà atteint (dans la fenêtre de lookahead).
        for (int j = Math.min(n - 1, index + LOOKAHEAD); j > index; j--) {
            if (reached(j, px, py, pz)) {
                index = j;
                break;
            }
        }

        if (index >= n - 1) {
            return Steer.idle(path.complete() ? Steer.Status.ARRIVED : Steer.Status.REPLAN, 0f);
        }

        // 2. Garde-fous : trop long, écarté, ou bloqué.
        if (ticks > maxTicks || distanceH(px, pz, path.centerX(index), path.centerZ(index)) > OFF_PATH_DISTANCE
                || isStuck(px, py, pz)) {
            return Steer.idle(Steer.Status.REPLAN, 0f);
        }

        // 3. Choisir le point visé (lissage), puis les touches.
        int target = smoothTarget(px, py, pz);
        double ax = path.centerX(target);
        double az = path.centerZ(target);
        float yaw = yawTo(px, pz, ax, az);

        MoveType move = path.move()[index + 1];
        boolean climbing = move == MoveType.CLIMB_UP || move == MoveType.CLIMB_DOWN;
        boolean forward = move != MoveType.CLIMB_DOWN; // en descente d'échelle on se laisse glisser
        boolean sprint = canSprint && !climbing;

        boolean jump = false;
        if (target == index + 1) {
            double dist = distanceH(px, pz, path.centerX(target), path.centerZ(target));
            if (move == MoveType.ASCEND && onGround && dist < 1.6) jump = true;
            if (move == MoveType.CLIMB_UP) jump = true;
            // Bord de la zone d'arrivée : on ralentit sur le dernier nœud pour ne pas dépasser.
            if (target == n - 1 && dist < 1.2) sprint = false;
        }
        if (inWater && path.y()[target] >= Math.floor(py)) jump = true; // rester en surface

        return new Steer(Steer.Status.FOLLOWING, yaw, forward, sprint, jump);
    }

    // ------------------------------------------------------------------ lissage

    /** Nœud le plus lointain atteignable en ligne droite sans quitter le sol plat. */
    private int smoothTarget(double px, double py, double pz) {
        int base = index + 1;
        int baseY = path.y()[index];
        int limit = Math.min(path.length() - 1, index + LOOKAHEAD);
        for (int k = limit; k > base; k--) {
            if (flatRun(index + 1, k, baseY) && straightWalkable(px, pz, path.centerX(k), path.centerZ(k), baseY)) {
                return k;
            }
        }
        return base;
    }

    /** Les nœuds from..to sont-ils tous des déplacements plats, sur le niveau {@code y} ? */
    private boolean flatRun(int from, int to, int y) {
        for (int i = from; i <= to; i++) {
            MoveType m = path.move()[i];
            if ((m != MoveType.TRAVERSE && m != MoveType.DIAGONAL) || path.y()[i] != y) return false;
        }
        return true;
    }

    /**
     * La ligne droite (avec la largeur du joueur : 4 coins) reste-t-elle sur du sol plein, corps libre ?
     * Échantillonnage tous les 0,25 bloc.
     */
    boolean straightWalkable(double sx, double sz, double ex, double ez, int y) {
        double dx = ex - sx;
        double dz = ez - sz;
        double len = Math.sqrt(dx * dx + dz * dz);
        int steps = Math.max(1, (int) Math.ceil(len / 0.25));
        for (int s = 0; s <= steps; s++) {
            double t = (double) s / steps;
            double cx = sx + dx * t;
            double cz = sz + dz * t;
            for (int c = 0; c < 4; c++) {
                int bx = (int) Math.floor(cx + ((c & 1) == 0 ? -PLAYER_HALF_WIDTH : PLAYER_HALF_WIDTH));
                int bz = (int) Math.floor(cz + ((c & 2) == 0 ? -PLAYER_HALF_WIDTH : PLAYER_HALF_WIDTH));
                if (world.cell(bx, y - 1, bz) != Cell.SOLID) return false;
                if (world.cell(bx, y, bz) != Cell.AIR || world.cell(bx, y + 1, bz) != Cell.AIR) return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ utilitaires

    private boolean reached(int i, double px, double py, double pz) {
        return distanceH(px, pz, path.centerX(i), path.centerZ(i)) < REACH_HORIZONTAL
                && Math.abs(py - path.y()[i]) <= REACH_VERTICAL;
    }

    /** « Bloqué » = ni déplacement horizontal ni vertical (échelle, chute) depuis STUCK_TICKS ticks. */
    private boolean isStuck(double px, double py, double pz) {
        if (Double.isNaN(stuckRefX)) {
            stuckRefX = px;
            stuckRefY = py;
            stuckRefZ = pz;
            return false;
        }
        if (distanceH(px, pz, stuckRefX, stuckRefZ) > STUCK_MOVE || Math.abs(py - stuckRefY) > STUCK_MOVE) {
            stuckRefX = px;
            stuckRefY = py;
            stuckRefZ = pz;
            stuckTicks = 0;
            return false;
        }
        return ++stuckTicks > STUCK_TICKS;
    }

    private static double distanceH(double ax, double az, double bx, double bz) {
        double dx = ax - bx;
        double dz = az - bz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Format yaw Minecraft : 0 = sud (+z), 90 = ouest (-x). */
    static float yawTo(double px, double pz, double tx, double tz) {
        return (float) Math.toDegrees(Math.atan2(-(tx - px), tz - pz));
    }
}

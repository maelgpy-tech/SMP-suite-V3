package dev.smpcompanion.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A* sur la grille de blocs, avec des mouvements typés (marche, diagonale, saut, chute, échelle).
 *
 * <p><b>Incrémentale</b> : {@link #advance(long)} travaille au plus N nanosecondes puis rend la main.
 * Le contrôleur l'appelle à chaque tick client avec un petit budget (~2 ms), ce qui évite tout accès
 * au monde depuis un autre thread (les chunks client ne sont pas thread-safe) sans jamais figer le jeu.
 *
 * <p><b>Jamais « pas de chemin » sans résultat utile</b> : si l'objectif est inatteignable, trop loin pour
 * le budget, ou au-delà des chunks chargés, on renvoie le meilleur chemin <em>partiel</em> (le plus proche
 * de l'objectif selon plusieurs pondérations) pour s'en approcher puis replanifier. L'idée vient de la
 * façon dont Baritone gère les longs trajets ; l'implémentation est entièrement indépendante.
 */
public final class AStarSearch {

    public enum State { RUNNING, FOUND, PARTIAL, FAILED }

    /** Pondérations de la métrique h + g/coef pour choisir le « meilleur nœud jusqu'ici ». */
    private static final double[] COEFFICIENTS = {1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 10.0};
    /** Un chemin partiel doit nous éloigner d'au moins ce nombre de blocs du départ, sinon c'est un échec. */
    private static final double MIN_PARTIAL_DISTANCE = 5.0;
    private static final double MIN_IMPROVEMENT = 0.01;

    private static final int[][] CARDINALS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final class Node {
        final int x, y, z;
        double g = Double.POSITIVE_INFINITY;
        double h;
        Node parent;
        MoveType move = MoveType.START;
        boolean closed;

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        double f() {
            return g + h;
        }
    }

    /** Entrée de file : copie du f au moment de l'insertion pour ignorer les entrées périmées. */
    private record Entry(Node node, double f) { }

    private final WorldView world;
    private final NavOptions opt;
    private final Goal goal;
    private final int startX, startY, startZ;

    private final Map<Long, Node> nodes = new HashMap<>();
    private final Map<Long, Cell> cellCache = new HashMap<>();
    private final PriorityQueue<Entry> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
    private final Node[] bestSoFar = new Node[COEFFICIENTS.length];
    private final double[] bestScore = new double[COEFFICIENTS.length];

    private State state = State.RUNNING;
    private Path result;
    private int expanded;
    private int unloadedHits;
    private long spentNanos;
    private boolean cancelled;

    public AStarSearch(WorldView world, NavOptions opt, int startX, int startY, int startZ, Goal goal) {
        this.world = world;
        this.opt = opt;
        this.goal = goal;
        this.startX = startX;
        this.startY = startY;
        this.startZ = startZ;

        Node start = node(startX, startY, startZ);
        start.g = 0;
        start.h = goal.heuristic(startX, startY, startZ);
        open.add(new Entry(start, start.f()));
        for (int i = 0; i < COEFFICIENTS.length; i++) {
            bestSoFar[i] = start;
            bestScore[i] = start.h;
        }
    }

    public State state() {
        return state;
    }

    /** Chemin trouvé (FOUND) ou partiel (PARTIAL) ; null sinon. */
    public Path result() {
        return result;
    }

    public int expandedNodes() {
        return expanded;
    }

    public void cancel() {
        cancelled = true;
        if (state == State.RUNNING) state = State.FAILED;
    }

    /** Travaille au plus {@code budgetNanos}. @return l'état après ce passage. */
    public State advance(long budgetNanos) {
        if (state != State.RUNNING) return state;
        long begin = System.nanoTime();
        long deadline = begin + budgetNanos;
        long totalDeadlineNanos = opt.maxSearchMs() * 1_000_000L;

        int sinceClock = 0;
        while (!open.isEmpty()) {
            if (cancelled) {
                state = State.FAILED;
                return state;
            }
            if ((++sinceClock & 31) == 0) {
                long now = System.nanoTime();
                if (now >= deadline) {
                    spentNanos += now - begin;
                    if (spentNanos >= totalDeadlineNanos) return finishPartial();
                    return state;
                }
            }
            if (expanded >= opt.maxNodes() || unloadedHits >= opt.maxUnloadedFetches()) {
                return finishPartial();
            }

            Entry entry = open.poll();
            Node cur = entry.node;
            if (cur.closed || entry.f > cur.f() + 1e-9) continue; // périmée
            cur.closed = true;
            expanded++;

            if (goal.isInGoal(cur.x, cur.y, cur.z)) {
                result = buildPath(cur, true);
                state = State.FOUND;
                return state;
            }
            expand(cur);
        }
        // File vide : tout ce qui est atteignable a été exploré sans toucher l'objectif.
        return finishPartial();
    }

    // ------------------------------------------------------------------ expansion

    private void expand(Node cur) {
        int x = cur.x, y = cur.y, z = cur.z;

        for (int[] d : CARDINALS) {
            int nx = x + d[0], nz = z + d[1];
            if (!columnReachable(nx, nz)) continue;
            tryTraverse(cur, nx, y, nz);
            tryAscend(cur, nx, y + 1, nz);
            tryDescend(cur, nx, nz);
        }
        for (int[] d : DIAGONALS) {
            int nx = x + d[0], nz = z + d[1];
            if (!columnReachable(nx, nz)) continue;
            tryDiagonal(cur, nx, nz);
        }
        tryClimb(cur);
    }

    /** Vérifie que la colonne voisine est dans un chunk chargé ; compte les accès « hors monde chargé ». */
    private boolean columnReachable(int nx, int nz) {
        if (world.isLoaded(nx, nz)) return true;
        unloadedHits++;
        return false;
    }

    private void tryTraverse(Node cur, int nx, int ny, int nz) {
        if (!standable(nx, ny, nz)) return;
        double base = cell(nx, ny, nz) == Cell.WATER ? ActionCosts.WATER_ONE_BLOCK : ActionCosts.SPRINT_ONE_BLOCK;
        relax(cur, nx, ny, nz, base + dangerPenalty(nx, ny, nz), MoveType.TRAVERSE);
    }

    private void tryDiagonal(Node cur, int nx, int nz) {
        int y = cur.y;
        if (!standable(nx, y, nz)) return;
        // Les deux colonnes latérales doivent être libres (pas de coin plein, pas de danger).
        if (!bodyFree(nx, y, cur.z) || !bodyFree(cur.x, y, nz)) return;
        double base = cell(nx, y, nz) == Cell.WATER ? ActionCosts.WATER_DIAGONAL : ActionCosts.SPRINT_DIAGONAL;
        relax(cur, nx, y, nz, base + dangerPenalty(nx, y, nz), MoveType.DIAGONAL);
    }

    private void tryAscend(Node cur, int nx, int ny, int nz) {
        if (ny + 1 > world.maxY()) return;
        if (!standable(nx, ny, nz)) return;
        // Il faut de la hauteur au-dessus de nous pour sauter.
        if (!bodyPassable(cell(cur.x, cur.y + 2, cur.z))) return;
        // On ne saute pas depuis une échelle ou en nageant vers un bloc plein plus haut que 1 : géré par standable.
        double cost = ActionCosts.SPRINT_ONE_BLOCK + ActionCosts.ASCEND_PENALTY + dangerPenalty(nx, ny, nz);
        relax(cur, nx, ny, nz, cost, MoveType.ASCEND);
    }

    private void tryDescend(Node cur, int nx, int nz) {
        int y = cur.y;
        // Pour marcher dans le vide, le corps doit passer dans la colonne voisine.
        if (!bodyFree(nx, y, nz)) return;
        for (int fall = 1; fall <= opt.maxFall(); fall++) {
            int ly = y - fall;
            if (ly - 1 < world.minY()) return;
            Cell feet = cell(nx, ly, nz);
            if (feet == Cell.SOLID || feet == Cell.DANGER) return; // bloqué ou atterrissage mortel
            Cell below = cell(nx, ly - 1, nz);
            boolean lands = below == Cell.SOLID || feet == Cell.WATER || feet == Cell.CLIMBABLE;
            if (lands) {
                if (standable(nx, ly, nz)) {
                    double cost = Math.max(ActionCosts.SPRINT_ONE_BLOCK, ActionCosts.fallTicks(fall)) + 1.0
                            + dangerPenalty(nx, ly, nz);
                    relax(cur, nx, ly, nz, cost, MoveType.DESCEND);
                }
                return;
            }
            if (below == Cell.DANGER) return; // lave en dessous : on ne tombe pas là-dedans
            // Sinon : on continue de tomber, le corps traverse (feet est de l'air).
        }
    }

    private void tryClimb(Node cur) {
        if (cell(cur.x, cur.y, cur.z) != Cell.CLIMBABLE) return;
        // Monter : la cellule du dessus doit être une échelle/liane ou libre (sommet de l'échelle).
        Cell up = cell(cur.x, cur.y + 1, cur.z);
        if (up == Cell.CLIMBABLE && bodyPassable(cell(cur.x, cur.y + 2, cur.z))) {
            relax(cur, cur.x, cur.y + 1, cur.z, ActionCosts.LADDER_UP, MoveType.CLIMB_UP);
        }
        Cell down = cell(cur.x, cur.y - 1, cur.z);
        if (down == Cell.CLIMBABLE) {
            relax(cur, cur.x, cur.y - 1, cur.z, ActionCosts.LADDER_DOWN, MoveType.CLIMB_DOWN);
        }
    }

    private void relax(Node from, int x, int y, int z, double cost, MoveType move) {
        if (y < world.minY() || y > world.maxY()) return;
        Node n = node(x, y, z);
        if (n.closed) return;
        double tentative = from.g + cost;
        if (n.g - tentative <= MIN_IMPROVEMENT) return;
        n.g = tentative;
        n.parent = from;
        n.move = move;
        open.add(new Entry(n, n.f()));

        for (int i = 0; i < COEFFICIENTS.length; i++) {
            double score = n.h + n.g / COEFFICIENTS[i];
            if (bestScore[i] - score > MIN_IMPROVEMENT) {
                bestScore[i] = score;
                bestSoFar[i] = n;
            }
        }
    }

    // ------------------------------------------------------------------ règles de marche

    /** Le corps (pieds + tête) tient dans ces deux cellules sans collision ni danger ? */
    private boolean bodyFree(int x, int y, int z) {
        return bodyPassable(cell(x, y, z)) && bodyPassable(cell(x, y + 1, z));
    }

    private boolean bodyPassable(Cell c) {
        return c == Cell.AIR || c == Cell.CLIMBABLE || (c == Cell.WATER && opt.allowSwim());
    }

    /** Peut-on se tenir (ou nager) ici ? */
    private boolean standable(int x, int y, int z) {
        if (!bodyFree(x, y, z)) return false;
        Cell feet = cell(x, y, z);
        if (feet == Cell.WATER || feet == Cell.CLIMBABLE) {
            return cell(x, y - 1, z) != Cell.DANGER;
        }
        return cell(x, y - 1, z) == Cell.SOLID;
    }

    private double dangerPenalty(int x, int y, int z) {
        for (int[] d : CARDINALS) {
            if (cell(x + d[0], y, z + d[1]) == Cell.DANGER) return ActionCosts.NEAR_DANGER_PENALTY;
        }
        return 0;
    }

    private Cell cell(int x, int y, int z) {
        long key = pack(x, y, z);
        Cell c = cellCache.get(key);
        if (c == null) {
            c = world.cell(x, y, z);
            cellCache.put(key, c);
        }
        return c;
    }

    // ------------------------------------------------------------------ résultat

    private State finishPartial() {
        for (int i = 0; i < bestSoFar.length; i++) {
            Node n = bestSoFar[i];
            double dx = n.x - startX;
            double dz = n.z - startZ;
            if (Math.sqrt(dx * dx + dz * dz) >= MIN_PARTIAL_DISTANCE) {
                result = buildPath(n, false);
                state = State.PARTIAL;
                return state;
            }
        }
        state = State.FAILED;
        return state;
    }

    private Path buildPath(Node end, boolean complete) {
        List<Node> chain = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) chain.add(n);
        Collections.reverse(chain);
        int len = chain.size();
        int[] xs = new int[len], ys = new int[len], zs = new int[len];
        MoveType[] moves = new MoveType[len];
        for (int i = 0; i < len; i++) {
            Node n = chain.get(i);
            xs[i] = n.x;
            ys[i] = n.y;
            zs[i] = n.z;
            moves[i] = n.move;
        }
        return new Path(xs, ys, zs, moves, complete);
    }

    private Node node(int x, int y, int z) {
        return nodes.computeIfAbsent(pack(x, y, z), k -> {
            Node n = new Node(x, y, z);
            n.h = goal.heuristic(x, y, z);
            return n;
        });
    }

    static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}

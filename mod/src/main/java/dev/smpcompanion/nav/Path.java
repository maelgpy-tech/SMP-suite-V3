package dev.smpcompanion.nav;

/**
 * Chemin calculé : suite de positions (blocs où se tiennent les pieds) et manière d'y arriver.
 *
 * @param complete true si le dernier nœud atteint l'objectif ; false pour un chemin partiel
 *                 (meilleure approche trouvée dans le temps imparti ou jusqu'au bord du monde chargé)
 */
public record Path(int[] x, int[] y, int[] z, MoveType[] move, boolean complete) {

    public int length() {
        return x.length;
    }

    public double centerX(int i) {
        return x[i] + 0.5;
    }

    public double centerZ(int i) {
        return z[i] + 0.5;
    }
}

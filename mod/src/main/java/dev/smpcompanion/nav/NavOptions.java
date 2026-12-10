package dev.smpcompanion.nav;

/** Réglages du pathfinder (dérivés de la section {@code nav} de la config). */
public record NavOptions(
        /** Chute maximale volontaire. 3 = aucun dégât de chute en survie. */
        int maxFall,
        boolean allowSwim,
        /** Nombre maximal de nœuds explorés avant d'abandonner et de renvoyer le meilleur chemin partiel. */
        int maxNodes,
        /** Durée totale maximale cumulée d'une recherche. */
        long maxSearchMs,
        /** Nombre de bords de chunks non chargés rencontrés avant d'arrêter (chemin partiel jusqu'au bord). */
        int maxUnloadedFetches) {

    public static NavOptions defaults() {
        return new NavOptions(3, true, 40_000, 1500, 60);
    }
}

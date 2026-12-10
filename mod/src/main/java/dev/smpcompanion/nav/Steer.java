package dev.smpcompanion.nav;

/**
 * Ordre de pilotage pour un tick : ce que le suiveur de chemin « appuie » comme touches.
 * Le contrôleur Minecraft les traduit en états de touches (jamais en paquets ni en téléportation).
 *
 * @param yaw cap visé, en degrés au format Minecraft (0 = sud, 90 = ouest)
 */
public record Steer(Status status, float yaw, boolean forward, boolean sprint, boolean jump) {

    public enum Status {
        /** On suit le chemin. */
        FOLLOWING,
        /** Objectif atteint : arrêter. */
        ARRIVED,
        /** Bloqué, écarté du chemin ou chemin partiel épuisé : recalculer depuis la position actuelle. */
        REPLAN
    }

    static Steer idle(Status s, float yaw) {
        return new Steer(s, yaw, false, false, false);
    }
}

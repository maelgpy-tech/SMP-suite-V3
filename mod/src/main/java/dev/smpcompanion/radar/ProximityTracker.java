package dev.smpcompanion.radar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Détecte l'entrée d'un joueur dans le rayon d'alerte, avec hystérésis : il faut sortir à
 * {@code rayon × 1,15} pour « sortir » vraiment, afin qu'un joueur qui oscille autour de la limite
 * ne déclenche pas une rafale de notifications.
 */
public final class ProximityTracker {

    public record Event(String name, double distance) { }

    private static final double HYSTERESIS = 1.15;

    private final Set<String> inside = new HashSet<>();

    /** @param distances joueurs actuellement visibles → distance. @return ceux qui viennent d'entrer. */
    public List<Event> update(Map<String, Double> distances, double radius) {
        List<Event> entered = new ArrayList<>();
        Set<String> stillInside = new HashSet<>();
        for (Map.Entry<String, Double> e : distances.entrySet()) {
            boolean wasInside = inside.contains(e.getKey());
            double limit = wasInside ? radius * HYSTERESIS : radius;
            if (e.getValue() <= limit) {
                stillInside.add(e.getKey());
                if (!wasInside) entered.add(new Event(e.getKey(), e.getValue()));
            }
        }
        inside.clear();
        inside.addAll(stillInside);
        return entered;
    }

    public void reset() {
        inside.clear();
    }
}

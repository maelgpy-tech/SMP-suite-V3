package dev.smpcompanion.radar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Compare la liste des joueurs connectés d'un tick à l'autre pour détecter arrivées et départs.
 * Le premier appel (connexion au serveur) ne produit aucun événement : on ne notifie pas tout le monde.
 */
public final class PresenceTracker {

    public record Change(List<String> joined, List<String> left) {
        public boolean isEmpty() {
            return joined.isEmpty() && left.isEmpty();
        }
    }

    private Set<String> previous;

    public Change update(Set<String> online) {
        List<String> joined = new ArrayList<>();
        List<String> left = new ArrayList<>();
        if (previous != null) {
            for (String n : online) if (!previous.contains(n)) joined.add(n);
            for (String n : previous) if (!online.contains(n)) left.add(n);
        }
        previous = new HashSet<>(online);
        return new Change(joined, left);
    }

    public void reset() {
        previous = null;
    }
}

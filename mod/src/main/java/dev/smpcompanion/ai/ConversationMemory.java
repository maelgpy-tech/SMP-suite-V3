package dev.smpcompanion.ai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Historique récent du chat servant de contexte à l'IA.
 *
 * <p>Confidentialité : chaque entrée porte le joueur avec qui elle a été échangée en privé
 * ({@code privatePeer}, null pour le chat public). Une réponse publique ne voit jamais les MP ;
 * une réponse privée ne voit que le chat public et ses propres échanges avec ce joueur.
 */
public final class ConversationMemory {

    public record Entry(String speaker, String text, String privatePeer) {
        public boolean isPrivate() {
            return privatePeer != null;
        }
    }

    private final Deque<Entry> entries = new ArrayDeque<>();

    public synchronized void add(Entry entry, int maxMessages) {
        entries.addLast(entry);
        while (entries.size() > Math.max(0, maxMessages)) {
            entries.pollFirst();
        }
    }

    /** @param peer joueur du MP en cours, ou null pour une réponse publique. */
    public synchronized List<Entry> snapshotFor(String peer) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (!e.isPrivate() || (peer != null && e.privatePeer().equalsIgnoreCase(peer))) {
                out.add(e);
            }
        }
        return out;
    }

    public synchronized void clear() {
        entries.clear();
    }

    public synchronized int size() {
        return entries.size();
    }
}

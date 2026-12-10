package dev.smpcompanion.radar;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Mémorise la dernière position vue de chaque joueur (en mémoire uniquement, jamais écrite sur disque). */
public final class LastKnownStore {

    private final Map<String, RadarModel.LastSeen> seen = new HashMap<>();
    private final Map<String, String> displayNames = new HashMap<>();

    public void update(String name, String dimension, double x, double y, double z, long nowMs) {
        String key = name.toLowerCase(Locale.ROOT);
        seen.put(key, new RadarModel.LastSeen(dimension, x, y, z, nowMs));
        displayNames.put(key, name);
    }

    public void forget(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        seen.remove(key);
        displayNames.remove(key);
    }

    public void clear() {
        seen.clear();
        displayNames.clear();
    }

    /** Vue avec les pseudos d'origine (casse conservée) comme clés. */
    public Map<String, RadarModel.LastSeen> snapshot() {
        Map<String, RadarModel.LastSeen> out = new HashMap<>();
        seen.forEach((k, v) -> out.put(displayNames.get(k), v));
        return out;
    }
}

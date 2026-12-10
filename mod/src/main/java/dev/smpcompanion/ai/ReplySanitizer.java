package dev.smpcompanion.ai;

import java.util.Optional;

/**
 * Dernier garde-fou avant l'envoi dans le chat : une sortie de LLM n'est jamais envoyée telle quelle.
 *
 * <ul>
 *   <li>une seule ligne, sans caractères de contrôle ni {@code §} ;</li>
 *   <li>jamais de « / » en tête : le modèle ne peut pas faire exécuter une commande au client ;</li>
 *   <li>longueur bornée (le chat Minecraft accepte 256 caractères au maximum).</li>
 * </ul>
 */
public final class ReplySanitizer {

    private static final int MC_CHAT_LIMIT = 256;

    private ReplySanitizer() { }

    public static Optional<String> clean(String raw, int maxChars, String prefix) {
        if (raw == null) return Optional.empty();
        // Codes de formatage « §x » d'abord (sinon la lettre resterait), puis tout caractère de contrôle.
        String text = raw.replaceAll("§.?", "").replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        text = text.replaceFirst("^[/\\s]+", "");
        if (text.isEmpty()) return Optional.empty();

        String pre = prefix == null ? "" : prefix;
        int budget = Math.max(10, Math.min(maxChars, MC_CHAT_LIMIT - pre.length()));
        if (text.length() > budget) {
            int cut = text.lastIndexOf(' ', budget - 1);
            text = text.substring(0, cut > budget / 2 ? cut : budget - 1).strip() + "…";
        }
        return Optional.of(pre + text);
    }
}

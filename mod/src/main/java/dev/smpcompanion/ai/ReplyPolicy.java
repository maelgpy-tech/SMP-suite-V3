package dev.smpcompanion.ai;

import dev.smpcompanion.chat.ChatParser;
import dev.smpcompanion.config.AppConfig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Décide si l'IA doit répondre à un message : déclencheurs (MP, mention, aléatoire), listes de
 * joueurs, cooldown par joueur et limite globale par minute. Pur Java, horloge injectée → testable.
 *
 * <p>Quand {@link #decide} renvoie « répondre », le quota est consommé immédiatement.
 */
public final class ReplyPolicy {

    public record Decision(boolean reply, boolean viaPrivate, String reason, String cleanedText) {
        static Decision no(String reason) {
            return new Decision(false, false, reason, "");
        }
    }

    private final Deque<Long> sentTimes = new ArrayDeque<>();
    private final Map<String, Long> lastReplyBySender = new HashMap<>();

    public synchronized Decision decide(ChatParser.Parsed msg, AppConfig cfg, long nowMs, double random01) {
        if (!cfg.ai.enabled) return Decision.no("IA désactivée");

        AppConfig.Triggers t = cfg.triggers;
        String senderKey = msg.sender().toLowerCase(Locale.ROOT);

        if (containsIgnoreCase(t.ignoredPlayers, msg.sender())) return Decision.no("joueur ignoré");
        if (!t.allowedPlayers.isEmpty() && !containsIgnoreCase(t.allowedPlayers, msg.sender())) {
            return Decision.no("joueur non autorisé");
        }

        boolean viaPrivate;
        String cleaned;
        if (msg.kind() == ChatParser.Kind.PRIVATE_IN) {
            if (!t.privateMessage) return Decision.no("MP désactivés");
            viaPrivate = true;
            cleaned = msg.text();
        } else {
            if (!t.publicChat) return Decision.no("chat public désactivé");
            viaPrivate = false;
            String stripped = stripMention(msg.text(), t.mentions);
            if (stripped != null) {
                cleaned = stripped.isBlank() ? msg.text() : stripped;
            } else if (t.randomReplyChance > 0 && random01 < t.randomReplyChance) {
                cleaned = msg.text();
            } else {
                return Decision.no("pas de mention");
            }
        }

        Long last = lastReplyBySender.get(senderKey);
        if (last != null && nowMs - last < t.cooldownSecondsPerPlayer * 1000L) {
            return Decision.no("cooldown");
        }

        while (!sentTimes.isEmpty() && nowMs - sentTimes.peekFirst() >= 60_000L) {
            sentTimes.pollFirst();
        }
        if (sentTimes.size() >= t.maxRepliesPerMinute) return Decision.no("limite par minute");

        sentTimes.addLast(nowMs);
        lastReplyBySender.put(senderKey, nowMs);
        return new Decision(true, viaPrivate, "ok", cleaned);
    }

    /**
     * @return le texte sans la mention si une mention est présente (au bon endroit : frontière de
     *         mot), sinon {@code null}.
     */
    static String stripMention(String text, java.util.List<String> mentions) {
        for (String m : mentions) {
            if (m == null || m.isBlank()) continue;
            String quoted = Pattern.quote(m.strip());
            // Frontières de mot uniquement si le bord du jeton est une lettre/un chiffre.
            String left = Character.isLetterOrDigit(m.strip().charAt(0)) ? "(?<![\\p{L}\\p{N}])" : "(?<![\\p{L}\\p{N}@])";
            String right = Character.isLetterOrDigit(m.strip().charAt(m.strip().length() - 1)) ? "(?![\\p{L}\\p{N}])" : "";
            Matcher matcher = Pattern.compile(left + quoted + right, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                    .matcher(text);
            if (matcher.find()) {
                String rest = matcher.replaceAll(" ").replaceAll("\\s+", " ").strip();
                return rest.replaceFirst("^[,:;!\\-\\s]+", "").strip();
            }
        }
        return null;
    }

    private static boolean containsIgnoreCase(java.util.List<String> list, String value) {
        for (String s : list) {
            if (s != null && s.equalsIgnoreCase(value)) return true;
        }
        return false;
    }
}

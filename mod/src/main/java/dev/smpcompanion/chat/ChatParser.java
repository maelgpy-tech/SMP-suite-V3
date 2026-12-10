package dev.smpcompanion.chat;

import dev.smpcompanion.config.AppConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Transforme une ligne de chat brute en message structuré (expéditeur + texte).
 *
 * <p>Les formats varient d'un serveur à l'autre (vanilla, Paper/Spigot, plugins de chat) et
 * même selon la langue du client : tout passe donc par des regex configurables. Chaque regex doit
 * définir les groupes nommés {@code sender} et {@code message}, et <b>être ancrée avec ^ et $</b> :
 * sans ancre, un joueur pourrait écrire dans le chat public une fausse ligne de MP pour piéger l'IA.
 *
 * <p>Ordre d'évaluation : ignore → MP reçu → chat public. Les messages dont l'expéditeur est le
 * joueur local sont toujours écartés (anti-boucle).
 */
public final class ChatParser {

    public enum Kind { PRIVATE_IN, PUBLIC }

    public record Parsed(Kind kind, String sender, String text) { }

    private static final Pattern COLOR_CODES = Pattern.compile("§.");

    private final List<Pattern> ignore = new ArrayList<>();
    private final List<Pattern> privateIn = new ArrayList<>();
    private final List<Pattern> publicChat = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();

    public ChatParser(AppConfig.ChatPatterns cfg) {
        compileAll(cfg.ignore, ignore, false);
        compileAll(cfg.privateIncoming, privateIn, true);
        compileAll(cfg.publicChat, publicChat, true);
    }

    /** Regex invalides ou sans groupes requis (à afficher dans les logs). */
    public List<String> errors() {
        return errors;
    }

    public Optional<Parsed> parse(String raw, String selfName) {
        if (raw == null) return Optional.empty();
        String line = COLOR_CODES.matcher(raw).replaceAll("").strip();
        if (line.isEmpty()) return Optional.empty();

        for (Pattern p : ignore) {
            if (p.matcher(line).find()) return Optional.empty();
        }

        Parsed result = firstMatch(privateIn, Kind.PRIVATE_IN, line);
        if (result == null) result = firstMatch(publicChat, Kind.PUBLIC, line);
        if (result == null) return Optional.empty();

        if (selfName != null && result.sender().equalsIgnoreCase(selfName)) return Optional.empty();
        return Optional.of(result);
    }

    private static Parsed firstMatch(List<Pattern> patterns, Kind kind, String line) {
        for (Pattern p : patterns) {
            Matcher m = p.matcher(line);
            if (m.find()) {
                String sender = m.group("sender");
                String message = m.group("message");
                if (sender != null && message != null && !message.isBlank()) {
                    return new Parsed(kind, sender.strip(), message.strip());
                }
            }
        }
        return null;
    }

    private void compileAll(List<String> sources, List<Pattern> out, boolean needGroups) {
        for (String src : sources) {
            try {
                if (needGroups && (!src.contains("(?<sender>") || !src.contains("(?<message>"))) {
                    errors.add("Regex sans groupes (?<sender>) et (?<message>) : " + src);
                    continue;
                }
                out.add(Pattern.compile(src));
            } catch (PatternSyntaxException e) {
                errors.add("Regex invalide « " + src + " » : " + e.getDescription());
            }
        }
    }
}

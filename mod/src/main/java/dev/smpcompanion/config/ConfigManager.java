package dev.smpcompanion.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Charge le JSON partagé et le recharge à chaud quand le launcher le modifie.
 *
 * <p>Principes : un JSON invalide ne casse jamais le jeu (on garde la dernière config valide),
 * et chaque rechargement produit une <em>nouvelle instance</em> d'{@link AppConfig}, ce qui permet
 * aux consommateurs de détecter le changement par simple comparaison d'identité.
 */
public final class ConfigManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String DEFAULT_RESOURCE = "/smpcompanion.default.json";

    private final Path file;
    private final Consumer<String> warn;
    private volatile AppConfig current = new AppConfig();
    private long lastModifiedMs = -1;

    public ConfigManager(Path file, Consumer<String> warn) {
        this.file = file;
        this.warn = warn;
    }

    public AppConfig get() {
        return current;
    }

    /** Écrit le fichier par défaut (identique à l'exemple fourni) s'il n'existe pas encore. */
    public void writeDefaultIfMissing() {
        if (Files.exists(file)) return;
        try (InputStream in = ConfigManager.class.getResourceAsStream(DEFAULT_RESOURCE)) {
            Files.createDirectories(file.getParent());
            if (in != null) {
                Files.copy(in, file);
            } else {
                Files.writeString(file, GSON.toJson(new AppConfig()), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            warn.accept("Impossible d'écrire la config par défaut : " + e.getMessage());
        }
    }

    /** Charge le fichier si sa date de modification a changé. @return true si une nouvelle config est active. */
    public synchronized boolean reloadIfChanged() {
        try {
            if (!Files.exists(file)) return false;
            long mtime = Files.getLastModifiedTime(file).toMillis();
            if (mtime == lastModifiedMs) return false;
            lastModifiedMs = mtime; // même en cas d'erreur : on ne re-parse pas un fichier cassé en boucle

            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                AppConfig loaded = GSON.fromJson(r, AppConfig.class);
                if (loaded == null) {
                    warn.accept("Config vide : on garde la précédente.");
                    return false;
                }
                sanitize(loaded);
                current = loaded;
                return true;
            }
        } catch (IOException | JsonSyntaxException e) {
            warn.accept("Config illisible (" + e.getMessage() + ") : on garde la précédente.");
            return false;
        }
    }

    /** Remet des valeurs sûres si le JSON contient du n'importe quoi (null, bornes absurdes). */
    static void sanitize(AppConfig c) {
        if (c.ai == null) c.ai = new AppConfig.Ai();
        if (c.persona == null) c.persona = new AppConfig.Persona();
        if (c.triggers == null) c.triggers = new AppConfig.Triggers();
        if (c.chatPatterns == null) c.chatPatterns = new AppConfig.ChatPatterns();
        if (c.memory == null) c.memory = new AppConfig.Memory();
        if (c.radar == null) c.radar = new AppConfig.Radar();
        if (c.nav == null) c.nav = new AppConfig.Nav();

        if (c.persona.extraRules == null) c.persona.extraRules = new java.util.ArrayList<>();
        if (c.triggers.mentions == null) c.triggers.mentions = new java.util.ArrayList<>();
        if (c.triggers.allowedPlayers == null) c.triggers.allowedPlayers = new java.util.ArrayList<>();
        if (c.triggers.ignoredPlayers == null) c.triggers.ignoredPlayers = new java.util.ArrayList<>();
        if (c.chatPatterns.privateIncoming == null) c.chatPatterns.privateIncoming = new java.util.ArrayList<>();
        if (c.chatPatterns.publicChat == null) c.chatPatterns.publicChat = new java.util.ArrayList<>();
        if (c.chatPatterns.ignore == null) c.chatPatterns.ignore = new java.util.ArrayList<>();

        // Le chat Minecraft est limité à 256 caractères.
        c.persona.maxReplyChars = Math.max(20, Math.min(c.persona.maxReplyChars, 240));
        c.ai.maxTokens = Math.max(16, Math.min(c.ai.maxTokens, 2000));
        c.ai.timeoutSeconds = Math.max(3, Math.min(c.ai.timeoutSeconds, 120));
        c.triggers.maxRepliesPerMinute = Math.max(0, c.triggers.maxRepliesPerMinute);
        c.triggers.randomReplyChance = Math.max(0.0, Math.min(1.0, c.triggers.randomReplyChance));
        c.triggers.reactionDelayMinMs = Math.max(0, c.triggers.reactionDelayMinMs);
        c.triggers.reactionDelayMaxMs = Math.max(c.triggers.reactionDelayMinMs, c.triggers.reactionDelayMaxMs);
        c.memory.maxMessages = Math.max(0, Math.min(c.memory.maxMessages, 100));
        c.radar.maxEntries = Math.max(1, Math.min(c.radar.maxEntries, 20));
        c.radar.alertRadius = Math.max(4.0, c.radar.alertRadius);
        c.nav.maxFallBlocks = Math.max(0, Math.min(c.nav.maxFallBlocks, 3)); // plus = dégâts de chute
        c.nav.maxSearchMs = Math.max(100, Math.min(c.nav.maxSearchMs, 10_000));
        c.nav.turnSpeedDegPerTick = Math.max(5.0, Math.min(c.nav.turnSpeedDegPerTick, 90.0));
        c.nav.followDistance = Math.max(1.5, c.nav.followDistance);
    }
}

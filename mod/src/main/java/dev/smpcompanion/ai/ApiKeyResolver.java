package dev.smpcompanion.ai;

import dev.smpcompanion.config.AppConfig;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Retrouve la clé API sans jamais la lire dans le JSON partagé.
 *
 * <p>Ordre : variable d'environnement {@code ai.apiKeyEnv} (posée par le launcher au démarrage du jeu,
 * depuis le coffre-fort de l'OS) puis fichier {@code ai.apiKeyFile}.
 */
public final class ApiKeyResolver {

    private ApiKeyResolver() { }

    public static Optional<String> resolve(AppConfig.Ai ai) {
        if (ai.apiKeyEnv != null && !ai.apiKeyEnv.isBlank()) {
            String v = System.getenv(ai.apiKeyEnv);
            if (v != null && !v.isBlank()) return Optional.of(v.strip());
        }
        if (ai.apiKeyFile != null && !ai.apiKeyFile.isBlank()) {
            try {
                String v = Files.readString(Path.of(ai.apiKeyFile), StandardCharsets.UTF_8).strip();
                if (!v.isEmpty()) return Optional.of(v);
            } catch (IOException | RuntimeException ignored) {
                // fichier absent ou chemin invalide : on retombe sur « pas de clé »
            }
        }
        return Optional.empty();
    }

    /** Un serveur local (Ollama, LM Studio) n'exige généralement pas de clé. */
    public static boolean isLoopback(String baseUrl) {
        try {
            String host = URI.create(baseUrl).getHost();
            return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
